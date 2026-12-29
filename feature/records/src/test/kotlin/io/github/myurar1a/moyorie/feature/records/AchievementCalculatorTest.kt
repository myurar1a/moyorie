package io.github.myurar1a.moyorie.feature.records

import io.github.myurar1a.moyorie.core.model.Line
import io.github.myurar1a.moyorie.core.model.Station
import io.github.myurar1a.moyorie.core.model.StationLine
import org.junit.Assert.assertEquals
import org.junit.Test

class AchievementCalculatorTest {
    @Test
    fun computesDenominatorFromActiveStationsOnlyAndSeparatesArchivedAndExtra() {
        val stations = listOf(
            Station("1", "1001", null, "函館", "はこだて", "函館", 41.7, 140.7, 1, isEkimemoActive = true, isRealClosed = false, "10", "JR函館本線", 1),
            Station("2", "1002", null, "仁山", "にやま", "仁山", 41.9, 140.6, 1, isEkimemoActive = true, isRealClosed = true, "10", "JR函館本線", 1),
            Station("20000", "9001", null, "拡張廃駅", "かくちょう", "拡張廃駅", 42.0, 140.8, 1, isEkimemoActive = false, isRealClosed = true, "20", "廃線", 1),
        )
        val lines = listOf(
            Line("10", "11101", "JR函館本線", "はこだて", "JR北海道", "#0072BC", isEkimemoActive = true, activeStationCount = 1, sortOrder = 0),
            Line("20", "99999", "廃線", "はいせん", null, null, isEkimemoActive = false, activeStationCount = 0, sortOrder = 1),
        )
        val sl = listOf(
            StationLine("1", "10", 0, 0),
            StationLine("2", "10", 0, 1),
            StationLine("20000", "20", 0, 0),
        )
        val accessed = setOf("1", "20000", "99999") // 1 active, 1 extra, 1 archived(missing from station.db)

        val summary = AchievementCalculator.compute(stations, lines, sl, accessed)
        assertEquals(1, summary.nationalAccessed)
        assertEquals(2, summary.nationalTotalActive)
        assertEquals(1, summary.extraAccessedCount)
        assertEquals(1, summary.archivedAccessedCount)
        assertEquals(1, summary.byPrefecture.size)
        assertEquals("北海道", summary.byPrefecture[0].label)
        assertEquals(1, summary.byPrefecture[0].accessedCount)
        assertEquals(2, summary.byPrefecture[0].totalActiveCount)
        assertEquals(1, summary.byLine.size) // extra line excluded
        assertEquals("JR函館本線", summary.byLine[0].label)
    }

    @Test
    fun recordsDefaultTabIsAccessHistory() {
        assertEquals(RecordsTab.ACCESS_HISTORY, RecordsUiState().defaultTab)
        assertEquals(0, RecordsTab.ACCESS_HISTORY.index)
    }
}
