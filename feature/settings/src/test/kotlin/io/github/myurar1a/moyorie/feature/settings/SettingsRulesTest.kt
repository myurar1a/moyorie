package io.github.myurar1a.moyorie.feature.settings

import io.github.myurar1a.moyorie.core.model.AppSettings
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SettingsRulesTest {
    @Test
    fun advancedSettingsGrayOutRulesMatchSpecification() {
        val base = SettingsRules.evaluateAdvanced(
            settings = AppSettings(includeExtraDataset = false),
            archivedAccessedCount = 0,
            extraStationCount = 0,
        )
        assertFalse(base.archivedEnabled)
        assertEquals("現在該当する駅はありません", base.archivedStatusText)
        assertFalse(base.extraDisplayEnabled)

        val extraFlagOnly = SettingsRules.evaluateAdvanced(
            settings = AppSettings(includeExtraDataset = true),
            archivedAccessedCount = 3,
            extraStationCount = 0,
        )
        assertTrue(extraFlagOnly.archivedEnabled)
        assertTrue(extraFlagOnly.archivedStatusText.contains("3"))
        assertFalse(extraFlagOnly.extraDisplayEnabled)

        val ready = SettingsRules.evaluateAdvanced(
            settings = AppSettings(includeExtraDataset = true),
            archivedAccessedCount = 3,
            extraStationCount = 2067,
        )
        assertTrue(ready.archivedEnabled)
        assertTrue(ready.extraDisplayEnabled)
    }

    @Test
    fun subSecondNoteAndLicenseCreditsMatchSpec() {
        assertTrue(SettingsRules.shouldShowSubSecondNote(999L))
        assertFalse(SettingsRules.shouldShowSubSecondNote(1_000L))

        val mainCredits = SettingsRules.buildLicenseCreditsText(includesExtra = false)
        assertTrue(mainCredits.contains("CC BY-SA 4.0"))
        assertFalse(mainCredits.contains("wikipedia"))

        val extraCredits = SettingsRules.buildLicenseCreditsText(includesExtra = true)
        assertTrue(extraCredits.contains("wikipedia - 日本の廃止鉄道路線"))
    }
}
