package io.github.myurar1a.moyorie.core.model

import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CoreModelTest {
    private val json = Json { ignoreUnknownKeys = true }

    @Test
    fun appSettingsDefaultsAndSerializationRoundTrip() {
        val settings = AppSettings()
        assertFalse(settings.showArchivedAccessedStations)
        assertFalse(settings.includeExtraDataset)
        assertFalse(settings.showExtraClosedStations)
        assertFalse(settings.showRadarCircles)
        assertEquals(500, settings.distanceCircleIntervalMeters)
        assertEquals(3, settings.distanceCircleCount)
        assertEquals("https://tiles.openfreemap.org/styles/fiord", settings.darkStyleUrl)
        assertEquals("https://tiles.openfreemap.org/styles/fiord", AppSettings.DEFAULT_DARK_STYLE_URL)
        assertTrue(settings.ttsAlwaysReadTargetAlert)
        assertEquals(TtsTargetFilter.ALL, settings.ttsTargetFilter)

        val encoded = json.encodeToString(AppSettings.serializer(), settings)
        val decoded = json.decodeFromString(AppSettings.serializer(), encoded)
        assertEquals(settings, decoded)
    }

    @Test
    fun dbMetadataDefaultsMatchCcBySa4() {
        val meta = DbMetadata(versionTag = "v20261225", stationCount = 9372, lineCount = 636, updatedAt = 0L)
        assertNull(meta.extraVersionTag)
        assertEquals(0, meta.extraStationCount)
        assertTrue(meta.licenseSummary.contains("CC BY-SA 4.0"))
        assertTrue(meta.licenseSummary.contains("駅データ.jp"))
        assertTrue(meta.licenseSummary.contains("国土数値情報"))
        assertTrue(meta.licenseSummary.contains("生命・安全"))
        assertFalse(meta.licenseSummary.contains("wikipedia"))
        assertTrue(DbMetadata.licenseSummary(includeExtra = true).contains("wikipedia"))
    }
}
