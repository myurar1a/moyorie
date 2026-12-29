package io.github.myurar1a.moyorie.core.engine

import io.github.myurar1a.moyorie.core.model.LineSearchTarget
import io.github.myurar1a.moyorie.core.model.Station
import java.text.Normalizer
import java.util.Locale

data class StationSearchResult(
    val station: Station,
    val rank: Int,
    val distanceMeters: Double?,
)

/**
 * Normalizes and ranks Japanese station & line search queries.
 * Supports `original_name` via [Station.searchText] and line `name_formal`.
 */
object StationSearchNormalizer {
    private val STRIP_REGEX = Regex("[\\s・･\\-ー－‐‑–—―]+")

    fun normalize(input: String): String {
        val nfkc = Normalizer.normalize(input, Normalizer.Form.NFKC)
        val lowered = nfkc.lowercase(Locale.ROOT)
        val hiragana = katakanaToHiragana(lowered)
        return STRIP_REGEX.replace(hiragana, "")
    }

    fun buildStationSearchText(
        name: String,
        originalName: String?,
        nameKana: String,
    ): String {
        val parts = LinkedHashSet<String>()
        parts.add(normalize(name))
        if (!originalName.isNullOrBlank() && originalName != name) {
            parts.add(normalize(originalName))
        }
        parts.add(normalize(nameKana))
        return parts.filter { it.isNotEmpty() }.joinToString(" ")
    }

    /**
     * Ranks stations matching [query]:
     * 1: Exact station name
     * 2: Station name / kana prefix
     * 3: Station name (or searchText name token) contains
     * 4: Kana contains
     * 5: Line match (`name` / `nameKana` / `nameFormal`)
     * Tie-breaker: `isEkimemoActive` desc, then distanceMeters asc (if position given).
     */
    fun search(
        query: String,
        stations: List<Station>,
        stationLinesByStationId: Map<String, List<LineSearchTarget>> = emptyMap(),
        currentLat: Double? = null,
        currentLng: Double? = null,
        distanceCalculator: DistanceCalculator = SimpleApproxDistanceCalculator,
    ): List<StationSearchResult> {
        val q = normalize(query)
        if (q.isEmpty()) return emptyList()

        val results = ArrayList<StationSearchResult>()
        for (station in stations) {
            val normName = normalize(station.name)
            val normKana = normalize(station.nameKana)
            val normSearch = station.searchText
            val lines = stationLinesByStationId[station.stationId].orEmpty()

            val rank = when {
                normName == q || normSearch.split(' ').firstOrNull { it == q } == q -> 1
                normName.startsWith(q) || normKana.startsWith(q) ||
                    normSearch.split(' ').any { it.startsWith(q) } -> 2
                normName.contains(q) || normSearch.contains(q) && !normKana.contains(q) -> 3
                normKana.contains(q) -> 4
                lines.any { lineMatches(q, it) } || normalize(station.primaryLineName).contains(q) -> 5
                else -> continue
            }

            val distance = if (currentLat != null && currentLng != null) {
                distanceCalculator.distanceMeters(currentLat, currentLng, station.lat, station.lng)
            } else {
                null
            }
            results.add(StationSearchResult(station, rank, distance))
        }

        return results.sortedWith(
            compareBy<StationSearchResult> { it.rank }
                .thenByDescending { it.station.isEkimemoActive }
                .thenBy { it.distanceMeters ?: Double.MAX_VALUE }
                .thenBy { it.station.stationId },
        )
    }

    private fun lineMatches(normalizedQuery: String, line: LineSearchTarget): Boolean {
        if (normalize(line.name).contains(normalizedQuery)) return true
        if (normalize(line.nameKana).contains(normalizedQuery)) return true
        val formal = line.nameFormal
        if (!formal.isNullOrBlank() && normalize(formal).contains(normalizedQuery)) return true
        return false
    }

    private fun katakanaToHiragana(text: String): String = buildString(text.length) {
        for (ch in text) {
            if (ch in '\u30A1'..'\u30F6') {
                append((ch.code - 0x60).toChar())
            } else {
                append(ch)
            }
        }
    }
}
