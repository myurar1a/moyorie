package io.github.myurar1a.moyorie.feature.settings

import io.github.myurar1a.moyorie.core.model.AppSettings
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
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
    fun styleUrlValidationRequiresHttpsHost() {
        assertNull(SettingsRules.validateStyleUrl("https://tiles.openfreemap.org/styles/liberty"))
        assertTrue(SettingsRules.validateStyleUrl("http://tiles.example.com/style.json") != null)
        assertTrue(SettingsRules.validateStyleUrl("https://") != null)
        assertTrue(SettingsRules.validateStyleUrl("https://localhost/style") != null)
        assertTrue(SettingsRules.validateStyleUrl("") != null)
        assertTrue(SettingsRules.validateStyleUrl("https://exa mple.com/style") != null)
    }

    @Test
    fun sliderClampsKeepRestoredValuesInRange() {
        assertEquals(0f, SettingsRules.clampMinDistanceMeters(-5f))
        assertEquals(100f, SettingsRules.clampMinDistanceMeters(500f))
        assertEquals(365, SettingsRules.clampTrackRetentionDays(10_000))
        assertEquals(1, SettingsRules.clampTrackRetentionDays(0))
        assertEquals(0.5, SettingsRules.clampNearbyRadiusKm(0.0), 0.0)
        assertEquals(50.0, SettingsRules.clampNearbyRadiusKm(500.0), 0.0)
        assertEquals(2.0f, SettingsRules.clampTtsSpeechRate(9f))
        assertEquals(15, SettingsRules.clampBannerDurationSec(99))
        // Max accuracy clamp widened to 1000m.
        assertEquals(1_000f, SettingsRules.clampAutoFillMaxAccuracyMeters(5_000f))
        assertEquals(2, SettingsRules.clampVibrationRepeatCount(1))
        assertEquals(5, SettingsRules.clampVibrationRepeatCount(9))
        assertEquals(3, SettingsRules.clampVibrationRepeatCount(3))
    }

    @Test
    fun reNotifyRandomRangeValidation() {
        assertNull(SettingsRules.validateReNotifyRandomRange(3, 8))
        assertNull(SettingsRules.validateReNotifyRandomRange(1, 120))
        // Lower bound must be strictly below the upper bound.
        assertTrue(SettingsRules.validateReNotifyRandomRange(8, 8) != null)
        assertTrue(SettingsRules.validateReNotifyRandomRange(9, 8) != null)
        assertTrue(SettingsRules.validateReNotifyRandomRange(0, 8) != null)
        assertTrue(SettingsRules.validateReNotifyRandomRange(3, 121) != null)
    }

    @Test
    fun subSecondNoteAndLicenseCreditsMatchSpec() {
        assertTrue(SettingsRules.shouldShowSubSecondNote(999L))
        assertFalse(SettingsRules.shouldShowSubSecondNote(1_000L))

        val mainCredits = SettingsRules.buildLicenseCreditsText(includesExtra = false)
        assertTrue(mainCredits.contains("Material Symbols"))
        assertTrue(mainCredits.contains("Apache License 2.0"))
        assertTrue(mainCredits.contains("CC BY-SA 4.0"))
        assertFalse(mainCredits.contains("wikipedia"))

        val extraCredits = SettingsRules.buildLicenseCreditsText(includesExtra = true)
        assertTrue(extraCredits.contains("wikipedia - 日本の廃止鉄道路線"))
    }
}
