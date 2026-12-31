package io.github.myurar1a.moyorie.core.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CoreUiLogicTest {

    // ---- Preset derivation ----

    @Test
    fun presetSelectionIsDerivedFromValue() {
        val presets = PresetCatalog.reNotifyFixedMinutes
        assertTrue(PresetLogic.isPresetValue(5, presets))
        assertFalse(PresetLogic.isPresetValue(9, presets))
        // Special values are presets too.
        assertTrue(PresetLogic.isPresetValue(0, PresetCatalog.reNotifyCooldownMinutes))
        assertTrue(PresetLogic.isPresetValue(-1, PresetCatalog.trackRetentionDays))
        assertTrue(PresetLogic.isPresetValue(-1, PresetCatalog.trackMaxSizeMb))
    }

    @Test
    fun floatPresetDerivationToleratesSliderArithmetic() {
        assertTrue(PresetLogic.isPresetFloat(0.85f, PresetCatalog.miniHudAlpha))
        // 17 * 0.05f from a snapped slider is not bit-identical to 0.85f.
        assertTrue(PresetLogic.isPresetFloat(17 * 0.05f, PresetCatalog.miniHudAlpha))
        assertFalse(PresetLogic.isPresetFloat(0.83f, PresetCatalog.miniHudAlpha))
        assertTrue(PresetLogic.isPresetDouble(7.5, PresetCatalog.nearbyRadiusKm))
        assertFalse(PresetLogic.isPresetDouble(7.0, PresetCatalog.nearbyRadiusKm))
    }

    @Test
    fun everyDefaultValueIsAPreset() {
        assertTrue(PresetLogic.isPresetValue(3_000L, PresetCatalog.minIntervalMs))
        assertTrue(PresetLogic.isPresetFloat(0f, PresetCatalog.minDistanceMeters))
        assertTrue(PresetLogic.isPresetFloat(100f, PresetCatalog.autoFillMaxAccuracyMeters))
        assertTrue(PresetLogic.isPresetValue(5_000L, PresetCatalog.trackLogMinIntervalMs))
        assertTrue(PresetLogic.isPresetFloat(20f, PresetCatalog.trackLogMinDistanceMeters))
        assertTrue(PresetLogic.isPresetValue(30, PresetCatalog.trackRetentionDays))
        assertTrue(PresetLogic.isPresetValue(50, PresetCatalog.trackMaxSizeMb))
        assertTrue(PresetLogic.isPresetValue(12, PresetCatalog.nearbyStationCount))
        assertTrue(PresetLogic.isPresetDouble(10.0, PresetCatalog.nearbyRadiusKm))
        assertTrue(PresetLogic.isPresetValue(500, PresetCatalog.distanceCircleIntervalMeters))
        assertTrue(PresetLogic.isPresetValue(5, PresetCatalog.reNotifyCooldownMinutes))
        assertTrue(PresetLogic.isPresetValue(5, PresetCatalog.reNotifyFixedMinutes))
        assertTrue(PresetLogic.isPresetValue(3, PresetCatalog.reNotifyRandomMinMinutes))
        assertTrue(PresetLogic.isPresetValue(8, PresetCatalog.reNotifyRandomMaxMinutes))
        assertTrue(PresetLogic.isPresetValue(500, PresetCatalog.defaultTargetRadiusMeters))
        assertTrue(PresetLogic.isPresetValue(3, PresetCatalog.distanceCircleCount))
        assertTrue(PresetLogic.isPresetValue(5, PresetCatalog.bannerDurationSec))
        assertTrue(PresetLogic.isPresetFloat(1.0f, PresetCatalog.ttsSpeechRate))
        assertTrue(PresetLogic.isPresetFloat(0.85f, PresetCatalog.miniHudAlpha))
        assertTrue(PresetLogic.isPresetValue(30, PresetCatalog.voronoiAccessedFillOpacityPercent))
        assertTrue(PresetLogic.isPresetValue(320, PresetCatalog.reNotifyFixedSeconds))
        assertTrue(PresetLogic.isPresetValue(320, PresetCatalog.reNotifyRandomSeconds))
        assertTrue(PresetLogic.isPresetValue(96, PresetCatalog.topBarOpacityPercent))
        assertTrue(PresetLogic.isPresetValue(48, PresetCatalog.navigationBarHeightDp))
    }

    @Test
    fun snapToStepClampsAndRounds() {
        assertEquals(5f, PresetLogic.snapToStep(4.6f, 1f, 0f, 10f))
        assertEquals(0f, PresetLogic.snapToStep(-3f, 1f, 0f, 10f))
        assertEquals(10f, PresetLogic.snapToStep(99f, 1f, 0f, 10f))
        assertEquals(0.85f, PresetLogic.snapToStep(0.853f, 0.01f, 0.3f, 1.0f), 0.001f)
    }

    // ---- Interval formatting (seconds, never ms) ----

    @Test
    fun intervalFormattingUsesSeconds() {
        assertEquals("0.2秒", SettingsValueFormat.formatIntervalMs(200L))
        assertEquals("0.5秒", SettingsValueFormat.formatIntervalMs(500L))
        assertEquals("0.75秒", SettingsValueFormat.formatIntervalMs(750L))
        assertEquals("1秒", SettingsValueFormat.formatIntervalMs(1_000L))
        assertEquals("1.5秒", SettingsValueFormat.formatIntervalMs(1_500L))
        assertEquals("3秒", SettingsValueFormat.formatIntervalMs(3_000L))
        assertEquals("10秒", SettingsValueFormat.formatIntervalMs(10_000L))
        assertEquals("1分", SettingsValueFormat.formatIntervalMs(60_000L))
        assertEquals("1分30秒", SettingsValueFormat.formatIntervalMs(90_000L))
        assertEquals("5分", SettingsValueFormat.formatIntervalMs(300_000L))
    }

    @Test
    fun intervalSecondsInputParsing() {
        assertEquals(500L, SettingsValueFormat.parseIntervalSecondsInput("0.5"))
        assertEquals(3_000L, SettingsValueFormat.parseIntervalSecondsInput("3"))
        assertEquals(90_000L, SettingsValueFormat.parseIntervalSecondsInput(" 90 "))
        assertNull(SettingsValueFormat.parseIntervalSecondsInput("abc"))
        assertNull(SettingsValueFormat.parseIntervalSecondsInput(""))
    }

    // ---- Color math ----

    @Test
    fun hexColorParseAndFormat() {
        assertEquals(0xFF43A047L, ColorMath.parseHexColor("#43A047"))
        assertEquals(0xFF43A047L, ColorMath.parseHexColor("43a047"))
        assertEquals("#43A047", ColorMath.formatHexColor(0xFF43A047L))
        assertNull(ColorMath.parseHexColor("#43A04"))
        assertNull(ColorMath.parseHexColor("#GGGGGG"))
        assertNull(ColorMath.parseHexColor(""))
        assertNull(ColorMath.parseHexColor("#FF43A047"))
    }

    @Test
    fun hsvRoundTrip() {
        for (argb in listOf(
            0xFFFF0000L, 0xFF00FF00L, 0xFF0000FFL, 0xFF43A047L,
            0xFFE53935L, 0xFF1E88E5L, 0xFF757575L, 0xFFFFFFFFL, 0xFF000000L,
        )) {
            val roundTripped = ColorMath.hsvToArgb(ColorMath.argbToHsv(argb))
            assertEquals(
                "round trip of ${ColorMath.formatHexColor(argb)}",
                argb, roundTripped,
            )
        }
        val red = ColorMath.argbToHsv(0xFFFF0000L)
        assertEquals(0f, red.hue, 0.01f)
        assertEquals(1f, red.saturation, 0.01f)
        assertEquals(1f, red.value, 0.01f)
        val green = ColorMath.argbToHsv(0xFF00FF00L)
        assertEquals(120f, green.hue, 0.01f)
    }

    // ---- Stepped slider steps (specified values) ----

    @Test
    fun specifiedStepListsMatchDesign() {
        assertEquals(
            listOf(1_000L, 2_000L, 3_000L, 4_000L, 5_000L, 10_000L, 15_000L, 30_000L, 60_000L),
            PresetCatalog.minIntervalMs,
        )
        assertEquals(
            listOf(0f, 5f, 10f, 15f, 20f, 30f, 40f, 50f, 75f, 100f),
            PresetCatalog.minDistanceMeters,
        )
        assertEquals(
            listOf(50f, 100f, 200f, 500f, 1_000f),
            PresetCatalog.autoFillMaxAccuracyMeters,
        )
        assertEquals(
            listOf(1, 2, 3, 4, 5, 6, 8, 10, 15, 20, 30),
            PresetCatalog.reNotifyFixedMinutes,
        )
        // Random bounds share the fixed-interval steps.
        assertEquals(PresetCatalog.reNotifyFixedMinutes, PresetCatalog.reNotifyRandomMinutes)
        assertEquals(
            listOf(50, 100, 150, 200, 250, 500, 1_000),
            PresetCatalog.defaultTargetRadiusMeters,
        )
        assertEquals(15, PresetCatalog.bannerDurationSec.last())
    }

    @Test
    fun presetIndexDerivationAndNearestStep() {
        val steps = listOf(0f, 5f, 10f, 15f)
        assertEquals(2, PresetLogic.presetIndexOrNull(10f, steps))
        // Off-step saved values derive to null -> custom display.
        assertNull(PresetLogic.presetIndexOrNull(7f, steps))
        assertEquals(1, PresetLogic.nearestPresetIndex(7f, steps))
        assertEquals(2, PresetLogic.nearestPresetIndex(8f, steps))
        // Ties resolve to the lower step; out-of-range clamps to the ends.
        assertEquals(1, PresetLogic.nearestPresetIndex(7.5f, steps))
        assertEquals(0, PresetLogic.nearestPresetIndex(-3f, steps))
        assertEquals(3, PresetLogic.nearestPresetIndex(99f, steps))
    }

    @Test
    fun rangeSliderClampsKeepLowerBelowUpper() {
        // Stepped indices: end thumb wins.
        assertEquals(2 to 5, PresetLogic.clampRangeIndices(2, 5, count = 11))
        assertEquals(4 to 5, PresetLogic.clampRangeIndices(5, 5, count = 11))
        assertEquals(4 to 5, PresetLogic.clampRangeIndices(9, 5, count = 11))
        assertEquals(0 to 1, PresetLogic.clampRangeIndices(0, 0, count = 11))
        assertEquals(9 to 10, PresetLogic.clampRangeIndices(9, 99, count = 11))
        assertEquals(0 to 10, PresetLogic.clampRangeIndices(-3, 99, count = 11))
        // Continuous custom range: at least minGap apart, inside bounds.
        assertEquals(
            3f to 8f,
            PresetLogic.clampCustomRange(3f, 8f, min = 1f, max = 120f, minGap = 1f),
        )
        assertEquals(
            7f to 8f,
            PresetLogic.clampCustomRange(8f, 8f, min = 1f, max = 120f, minGap = 1f),
        )
        assertEquals(
            1f to 2f,
            PresetLogic.clampCustomRange(0f, 1f, min = 1f, max = 120f, minGap = 1f),
        )
        assertEquals(
            119f to 120f,
            PresetLogic.clampCustomRange(130f, 200f, min = 1f, max = 120f, minGap = 1f),
        )
    }

    @Test
    fun readableTextColorPicksBlackOrWhiteByContrast() {
        assertEquals(0xFF000000L, ColorMath.readableTextColorArgb(0xFFFFFFFFL))
        assertEquals(0xFFFFFFFFL, ColorMath.readableTextColorArgb(0xFF000000L))
        assertEquals(0xFF000000L, ColorMath.readableTextColorArgb(0xFF1E88E5L))
        assertEquals(0xFF000000L, ColorMath.readableTextColorArgb(0xFFFDD835L))
        assertEquals(0xFFFFFFFFL, ColorMath.readableTextColorArgb(0xFF455A64L))
    }
}
