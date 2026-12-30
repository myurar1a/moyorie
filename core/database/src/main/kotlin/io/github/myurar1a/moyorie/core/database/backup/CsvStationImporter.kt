package io.github.myurar1a.moyorie.core.database.backup

import androidx.room.withTransaction
import io.github.myurar1a.moyorie.core.database.user.UserDatabase
import io.github.myurar1a.moyorie.core.engine.SimpleApproxDistanceCalculator
import io.github.myurar1a.moyorie.core.engine.StationSearchNormalizer
import io.github.myurar1a.moyorie.core.model.AccessSource
import io.github.myurar1a.moyorie.core.model.NewStationClassifier
import io.github.myurar1a.moyorie.core.model.NewStationEvent
import io.github.myurar1a.moyorie.core.model.Station
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.OffsetDateTime
import java.time.format.DateTimeFormatter
import java.time.format.ResolverStyle
import java.nio.ByteBuffer
import java.nio.charset.Charset
import java.nio.charset.CodingErrorAction

data class CsvColumnMapping(
    val stationIdCol: Int? = null,
    val sourceCodeCol: Int? = null,
    val stationNameCol: Int? = null,
    val lineNameCol: Int? = null,
    val latCol: Int? = null,
    val lngCol: Int? = null,
    val accessedAtCol: Int? = null,
    val accessCountCol: Int? = null,
    val hasHeader: Boolean = true,
)

data class CsvPreview(
    val charsetName: String,
    val rows: List<List<String>>,
)

sealed interface CsvResolutionResult {
    data class Resolved(val rowIndex: Int, val station: Station, val accessedAtMs: Long, val count: Int) : CsvResolutionResult
    data class NeedsReview(val rowIndex: Int, val rawRow: List<String>, val candidates: List<Station>) : CsvResolutionResult
    data class Unresolved(val rowIndex: Int, val rawRow: List<String>) : CsvResolutionResult
}

/**
 * Outcome of committing resolved CSV rows. [redNewCount]/[yellowNewCount]/
 * [todayNewCount] count distinct stations whose imported access produced
 * that new-station event (classified against the pre-import records, in
 * chronological row order per station; a station imported across months
 * can count in more than one category); [unknownDateCount] counts rows
 * imported with an unknown access date.
 */
data class CsvCommitResult(
    val importedRowCount: Int,
    val redNewCount: Int,
    val yellowNewCount: Int,
    val todayNewCount: Int,
    val unknownDateCount: Int,
)

data class CsvImportPlan(
    val charsetName: String,
    val resolved: List<CsvResolutionResult.Resolved>,
    val needsReview: List<CsvResolutionResult.NeedsReview>,
    val unresolved: List<CsvResolutionResult.Unresolved>,
)

/**
 * Generic CSV importer supporting UTF-8 (with/without BOM) and Shift_JIS (CP932) auto-detection,
 * preview parsing, and 5-step station resolution:
 * 1. `station_id` exact match
 * 2. `source_code` exact match
 * 3. normalized `name` exact match (including `original_name` token)
 * 4. `lineName` partial match or nearest `lat,lng` within 1km
 * 5. ambiguous multiple candidates separated into [CsvImportPlan.needsReview]
 */
class CsvStationImporter {
    private val cp932: Charset = Charset.forName("MS932")

    fun detectAndDecode(bytes: ByteArray): Pair<String, String> {
        if (bytes.size >= 3 &&
            bytes[0] == 0xEF.toByte() &&
            bytes[1] == 0xBB.toByte() &&
            bytes[2] == 0xBF.toByte()
        ) {
            return "UTF-8-BOM" to String(bytes, 3, bytes.size - 3, Charsets.UTF_8)
        }
        val utf8 = tryDecodeStrict(bytes, Charsets.UTF_8)
        if (utf8 != null) return "UTF-8" to utf8
        return "MS932" to String(bytes, cp932)
    }

    fun preview(bytes: ByteArray, maxRows: Int = 5): CsvPreview {
        val (charsetName, text) = detectAndDecode(bytes)
        val rows = parseCsv(text).take(maxRows)
        return CsvPreview(charsetName = charsetName, rows = rows)
    }

    /**
     * [defaultTimestampMs] is kept for call-site compatibility but no
     * longer used: rows without a parseable datetime are imported as
     * "accessed at an unknown date" (`accessedAtMs = 0`) instead of being
     * stamped with the import time.
     */
    fun planImport(
        bytes: ByteArray,
        mapping: CsvColumnMapping,
        stations: List<Station>,
        defaultTimestampMs: Long = 0L,
        timestampParser: (String) -> Long? = ::parseCsvTimestampMs,
    ): CsvImportPlan {
        val (charsetName, text) = detectAndDecode(bytes)
        val allRows = parseCsv(text)
        val startIdx = if (mapping.hasHeader && allRows.isNotEmpty()) 1 else 0

        val byId = stations.associateBy { it.stationId }
        val bySourceCode = stations.groupBy { it.sourceCode }
        val byNormName = HashMap<String, MutableList<Station>>()
        for (s in stations) {
            val tokens = LinkedHashSet<String>()
            tokens.add(StationSearchNormalizer.normalize(s.name))
            val searchTokens = s.searchText.split(' ').filter { it.isNotBlank() }
            if (searchTokens.size >= 2) {
                tokens.addAll(searchTokens.dropLast(1))
            }
            for (t in tokens) {
                if (t.isNotEmpty()) byNormName.getOrPut(t) { ArrayList() }.add(s)
            }
        }

        val resolved = ArrayList<CsvResolutionResult.Resolved>()
        val needsReview = ArrayList<CsvResolutionResult.NeedsReview>()
        val unresolved = ArrayList<CsvResolutionResult.Unresolved>()

        for (i in startIdx until allRows.size) {
            val row = allRows[i]
            if (row.all { it.isBlank() }) continue

            val accessedAtMs = mapping.accessedAtCol?.let { row.getOrNull(it) }
                ?.let(timestampParser)?.takeIf { it > 0L } ?: 0L
            val count = mapping.accessCountCol?.let { row.getOrNull(it)?.trim()?.toIntOrNull() }
                ?.coerceAtLeast(1) ?: 1

            // 1. station_id exact match
            val rawId = mapping.stationIdCol?.let { row.getOrNull(it)?.trim() }.orEmpty()
            val byIdHit = if (rawId.isNotEmpty()) byId[rawId] else null
            if (byIdHit != null) {
                resolved.add(CsvResolutionResult.Resolved(i, byIdHit, accessedAtMs, count))
                continue
            }

            // 2. source_code exact match
            val rawCode = mapping.sourceCodeCol?.let { row.getOrNull(it)?.trim() }.orEmpty()
            val byCodeHits = if (rawCode.isNotEmpty()) bySourceCode[rawCode].orEmpty() else emptyList()
            if (byCodeHits.size == 1) {
                resolved.add(CsvResolutionResult.Resolved(i, byCodeHits[0], accessedAtMs, count))
                continue
            }
            if (byCodeHits.size > 1) {
                // Duplicate source_code must not silently resolve to the last station.
                needsReview.add(
                    CsvResolutionResult.NeedsReview(i, row, byCodeHits.distinctBy { it.stationId }),
                )
                continue
            }

            // 3. normalized station name exact match
            val rawName = mapping.stationNameCol?.let { row.getOrNull(it)?.trim() }.orEmpty()
            var candidates: List<Station> = if (rawName.isNotEmpty()) {
                byNormName[StationSearchNormalizer.normalize(rawName)].orEmpty().distinctBy { it.stationId }
            } else {
                emptyList()
            }

            if (candidates.size == 1) {
                resolved.add(CsvResolutionResult.Resolved(i, candidates[0], accessedAtMs, count))
                continue
            }

            // 4. disambiguate (or resolve) by line name partial match / lat+lng within 1km
            val rawLine = mapping.lineNameCol?.let { row.getOrNull(it)?.trim() }.orEmpty()
            if (candidates.size > 1 && rawLine.isNotEmpty()) {
                val normLine = StationSearchNormalizer.normalize(rawLine)
                val narrowed = candidates.filter {
                    StationSearchNormalizer.normalize(it.primaryLineName).contains(normLine)
                }
                if (narrowed.size == 1) {
                    resolved.add(CsvResolutionResult.Resolved(i, narrowed[0], accessedAtMs, count))
                    continue
                } else if (narrowed.isNotEmpty()) {
                    candidates = narrowed
                }
            }

            val lat = mapping.latCol?.let { row.getOrNull(it)?.trim()?.toDoubleOrNull() }
            val lng = mapping.lngCol?.let { row.getOrNull(it)?.trim()?.toDoubleOrNull() }
            if (lat != null && lng != null) {
                val pool = candidates.ifEmpty { stations }
                val nearest = pool
                    .map { it to SimpleApproxDistanceCalculator.distanceMeters(lat, lng, it.lat, it.lng) }
                    .filter { it.second <= MAX_COORD_MATCH_METERS }
                    .minByOrNull { it.second }
                if (nearest != null) {
                    resolved.add(CsvResolutionResult.Resolved(i, nearest.first, accessedAtMs, count))
                    continue
                }
            }

            // 5. unresolved or ambiguous -> review UI
            if (candidates.size > 1) {
                needsReview.add(CsvResolutionResult.NeedsReview(i, row, candidates))
            } else {
                unresolved.add(CsvResolutionResult.Unresolved(i, row))
            }
        }

        return CsvImportPlan(
            charsetName = charsetName,
            resolved = resolved,
            needsReview = needsReview,
            unresolved = unresolved,
        )
    }

    /**
     * Commits resolved rows in a single transaction and reports the
     * red/yellow/today new-station breakdown. Rows for the same station
     * are applied in chronological order (unknown dates last) so the
     * classification and the per-month rows are correct even when the CSV
     * lists a station several times across different months.
     */
    suspend fun commitResolved(
        items: List<CsvResolutionResult.Resolved>,
        userDatabase: UserDatabase,
        nowMs: Long,
        mergeSumCount: Boolean = false,
    ): CsvCommitResult {
        val ordered = items.sortedWith(
            compareBy(
                { it.station.stationId },
                { if (it.accessedAtMs > 0L) it.accessedAtMs else Long.MAX_VALUE },
                { it.rowIndex },
            ),
        )
        val redStations = HashSet<String>()
        val yellowStations = HashSet<String>()
        val todayStations = HashSet<String>()
        var unknownDateCount = 0
        // Single transaction (docs/01 section 6.2): a failure midway must
        // not leave a partially imported CSV behind.
        userDatabase.withTransaction {
            val userDao = userDatabase.userDao()
            for (item in ordered) {
                if (item.accessedAtMs <= 0L) unknownDateCount++
                val event = userDao.upsertAccess(
                    stationId = item.station.stationId,
                    eventTimestampMs = item.accessedAtMs,
                    accessSource = AccessSource.CSV_IMPORT,
                    stationNameSnapshot = item.station.name,
                    lineNameSnapshot = item.station.primaryLineName,
                    latSnapshot = item.station.lat,
                    lngSnapshot = item.station.lng,
                    nowMs = nowMs,
                    importedCountOrOne = item.count,
                    isMergeImport = true,
                    mergeSumCount = mergeSumCount,
                )
                when (event) {
                    NewStationEvent.RED -> redStations.add(item.station.stationId)
                    NewStationEvent.YELLOW -> yellowStations.add(item.station.stationId)
                    NewStationEvent.TODAY -> todayStations.add(item.station.stationId)
                    NewStationEvent.NONE -> Unit
                }
            }
        }
        return CsvCommitResult(
            importedRowCount = items.size,
            redNewCount = redStations.size,
            yellowNewCount = yellowStations.size,
            todayNewCount = todayStations.size,
            unknownDateCount = unknownDateCount,
        )
    }

    internal fun parseCsv(text: String): List<List<String>> {
        val rows = ArrayList<List<String>>()
        var currentRow = ArrayList<String>()
        val field = StringBuilder()
        var inQuotes = false
        var i = 0
        while (i < text.length) {
            val ch = text[i]
            when {
                inQuotes -> {
                    if (ch == '"') {
                        if (i + 1 < text.length && text[i + 1] == '"') {
                            field.append('"')
                            i++
                        } else {
                            inQuotes = false
                        }
                    } else {
                        field.append(ch)
                    }
                }
                ch == '"' && field.isEmpty() -> inQuotes = true
                ch == '"' -> field.append(ch)
                ch == ',' -> {
                    currentRow.add(field.toString())
                    field.clear()
                }
                ch == '\r' -> {
                    if (i + 1 < text.length && text[i + 1] == '\n') i++
                    currentRow.add(field.toString())
                    field.clear()
                    rows.add(currentRow)
                    currentRow = ArrayList()
                }
                ch == '\n' -> {
                    currentRow.add(field.toString())
                    field.clear()
                    rows.add(currentRow)
                    currentRow = ArrayList()
                }
                else -> field.append(ch)
            }
            i++
        }
        if (field.isNotEmpty() || currentRow.isNotEmpty()) {
            currentRow.add(field.toString())
            rows.add(currentRow)
        }
        return rows
    }

    private fun tryDecodeStrict(bytes: ByteArray, charset: Charset): String? = try {
        val decoder = charset.newDecoder()
            .onMalformedInput(CodingErrorAction.REPORT)
            .onUnmappableCharacter(CodingErrorAction.REPORT)
        decoder.decode(ByteBuffer.wrap(bytes)).toString()
    } catch (_: Exception) {
        null
    }

    companion object {
        const val MAX_COORD_MATCH_METERS = 1_000.0

        private val DATE_TIME_FORMATS = listOf(
            "uuuu/M/d H:mm:ss",
            "uuuu/M/d H:mm",
            "uuuu-M-d H:mm:ss",
            "uuuu-M-d H:mm",
            "uuuu/MM/dd HH:mm:ss",
            "uuuu/MM/dd HH:mm",
            "uuuu-MM-dd HH:mm:ss",
            "uuuu-MM-dd HH:mm",
            "uuuu.MM.dd HH:mm:ss",
            "uuuu.MM.dd HH:mm",
            "uuuu/MM/dd'T'HH:mm:ss",
            "uuuu-MM-dd'T'HH:mm:ss",
            "uuuu年M月d日 H時m分s秒",
            "uuuu年M月d日 H時m分",
        ).map { DateTimeFormatter.ofPattern(it).withResolverStyle(ResolverStyle.STRICT) }

        private val DATE_FORMATS = listOf(
            "uuuu/M/d",
            "uuuu-M-d",
            "uuuu/MM/dd",
            "uuuu-MM-dd",
            "uuuu.MM.dd",
            "uuuu年M月d日",
            "uuuuMMdd",
        ).map { DateTimeFormatter.ofPattern(it).withResolverStyle(ResolverStyle.STRICT) }

        /**
         * Parses a CSV datetime cell to epoch millis, or null when blank /
         * unparseable (the caller then records an unknown access date).
         * Naive datetimes are interpreted in Asia/Tokyo. Accepted forms:
         * `yyyy/MM/dd`, `yyyy-MM-dd`, `yyyy.MM.dd`, `yyyyMMdd`,
         * `yyyy/M/d` with Japanese date units, each optionally with
         * `HH:mm[:ss]` (space or `T` separated), ISO-8601 with offset/`Z`,
         * epoch millis, and 10-digit epoch seconds.
         */
        fun parseCsvTimestampMs(raw: String): Long? {
            val text = raw.trim()
            if (text.isEmpty()) return null

            // Pure digits: epoch millis, 10-digit epoch seconds, or yyyyMMdd.
            if (text.all { it.isDigit() }) {
                return when {
                    text.length == 8 -> parseDate(text)?.let { startOfDayMs(it) }
                    text.length == 10 -> text.toLongOrNull()?.times(1_000L)
                    else -> text.toLongOrNull()?.takeIf { it > 0L }
                }
            }

            // ISO-8601 with an explicit offset or Z.
            runCatching { OffsetDateTime.parse(text) }
                .getOrNull()?.let { return it.toInstant().toEpochMilli() }
            runCatching { Instant.parse(text) }
                .getOrNull()?.let { return it.toEpochMilli() }

            // Fractional seconds are dropped before the strict formats.
            val withoutFraction = text.replace(FRACTION_REGEX, "")
            for (format in DATE_TIME_FORMATS) {
                runCatching { LocalDateTime.parse(withoutFraction, format) }
                    .getOrNull()
                    ?.let { return it.atZone(NewStationClassifier.ZONE).toInstant().toEpochMilli() }
            }
            return parseDate(withoutFraction)?.let { startOfDayMs(it) }
        }

        private val FRACTION_REGEX = Regex("""\.(\d{1,9})$""")

        private fun parseDate(text: String): LocalDate? {
            for (format in DATE_FORMATS) {
                runCatching { LocalDate.parse(text, format) }.getOrNull()?.let { return it }
            }
            return null
        }

        private fun startOfDayMs(date: LocalDate): Long =
            date.atStartOfDay(NewStationClassifier.ZONE).toInstant().toEpochMilli()
    }
}
