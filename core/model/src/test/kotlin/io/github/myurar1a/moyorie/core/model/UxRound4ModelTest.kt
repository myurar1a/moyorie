package io.github.myurar1a.moyorie.core.model

import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class UxRound4ModelTest {
    private val json = Json { ignoreUnknownKeys = true }

    @Test
    fun reminderSecondsMigrateFromLegacyMinutes() {
        val old = json.decodeFromString(
            AppSettings.serializer(),
            """{"reNotifyFixedMinutes":5,"reNotifyRandomMinMinutes":3,"reNotifyRandomMaxMinutes":8}""",
        ).normalized()
        assertEquals(300, old.reNotifyFixedSeconds)
        assertEquals(180, old.reNotifyRandomMinSeconds)
        assertEquals(480, old.reNotifyRandomMaxSeconds)
    }

    @Test
    fun reminderSecondsMirrorRoundedMinutesForDowngrade() {
        val s = AppSettings(
            reNotifyFixedSeconds = 320,
            reNotifyRandomMinSeconds = 320,
            reNotifyRandomMaxSeconds = 600,
        ).normalized()
        assertEquals(320, s.reNotifyFixedSeconds)
        // 5min20s mirrors to 5min for old versions.
        assertEquals(5, s.reNotifyFixedMinutes)
        assertEquals(5, s.reNotifyRandomMinMinutes)
        assertEquals(10, s.reNotifyRandomMaxMinutes)
        // Idempotent.
        assertEquals(s, s.normalized())
    }

    @Test
    fun reminderSecondsClampAndRangeRepair() {
        val s = AppSettings(
            reNotifyFixedSeconds = 0,
            reNotifyRandomMinSeconds = 9000,
            reNotifyRandomMaxSeconds = 10,
        ).normalized()
        assertEquals(1, s.reNotifyFixedSeconds)
        val range = s.reNotifyRandomSecondsResolved()
        assertTrue(range.first < range.last)
        assertTrue(range.last <= 7200)
    }

    @Test
    fun mapThemeResolvesIndependentlyOfAppTheme() {
        assertFalse(MapThemeMode.FOLLOW_APP.isDark(appDark = false))
        assertTrue(MapThemeMode.FOLLOW_APP.isDark(appDark = true))
        assertFalse(MapThemeMode.LIGHT.isDark(appDark = true))
        assertTrue(MapThemeMode.DARK.isDark(appDark = false))
        assertEquals(MapThemeMode.FOLLOW_APP, AppSettings().mapThemeMode)
    }

    @Test
    fun accessedFillOpacityPercentDefaultsAndMirrors() {
        assertEquals(30, AppSettings().voronoiAccessedFillOpacityPercent)
        // Old float value is reset (new field), percent mirrors back.
        val s = AppSettings(
            voronoiAccessedFillOpacity = 0.18f,
            voronoiAccessedFillOpacityPercent = 45,
        ).normalized()
        assertEquals(45, s.voronoiAccessedFillOpacityPercent)
        assertEquals(0.45f, s.voronoiAccessedFillOpacity)
        assertEquals(
            100,
            AppSettings(voronoiAccessedFillOpacityPercent = 250)
                .normalized().voronoiAccessedFillOpacityPercent,
        )
    }

    @Test
    fun layoutDefaults() {
        val s = AppSettings()
        assertEquals(96, s.topBarOpacityPercent)
        assertNull(s.topBarBackgroundColorHex)
        assertEquals(48, s.navigationBarHeightDp)
        assertFalse(s.navigationBarShowLabels)
        assertFalse(s.keepScreenOnWhileTracking)
        assertFalse(s.reNotifyDuringPause)
        assertFalse(s.pauseMovementCheckEnabled)
        assertTrue(s.pauseMovementCheckSyncWithReminder)
        assertEquals(100, s.pauseMovementThresholdMeters)
        assertFalse(s.pauseMovementAutoResume)
    }

    @Test
    fun vibrationSpeedMigratesFromLegacyTimeScale() {
        // Legacy 50% duration scale = twice as fast = x2.0.
        assertEquals(200, VibrationSpec(timeScalePercent = 50).speedPercent())
        // Legacy 200% duration = half speed = x0.5.
        assertEquals(50, VibrationSpec(timeScalePercent = 200).speedPercent())
        assertEquals(133, VibrationSpec(timeScalePercent = 75).speedPercent())
        // Sanitized mirrors back for downgrade.
        val s = VibrationSpec(speedMultiplierPercent = 125).sanitized()
        assertEquals(125, s.speedPercent())
        assertEquals(80, s.timeScalePercent)
        // Larger multiplier = shorter waveform.
        val fast = VibrationWaveform.timings(
            VibrationSpec(VibrationPattern.LONG, speedMultiplierPercent = 200),
        )!!
        val slow = VibrationWaveform.timings(
            VibrationSpec(VibrationPattern.LONG, speedMultiplierPercent = 50),
        )!!
        assertEquals(200L, fast.sum())
        assertEquals(800L, slow.sum())
    }

    @Test
    fun vibrationPresetsHaveAmplitudeCurvesAndFallback() {
        for (preset in VibrationPreset.entries) {
            val spec = VibrationSpec(preset = preset)
            val timings = VibrationWaveform.timings(spec)!!
            val amplitudes = VibrationWaveform.amplitudes(spec)!!
            assertEquals(timings.size, amplitudes.size)
            assertTrue(amplitudes.any { it in 1..255 })
            // Fallback pattern is mirrored for old versions.
            assertEquals(preset.fallbackPattern, spec.sanitized().pattern)
            // No amplitude control -> plain fallback shape.
            val effective = VibrationWaveform.effectiveSpec(spec, false)
            assertNull(effective.preset)
            assertEquals(preset.fallbackPattern, effective.pattern)
        }
        // Rise curve ascends, fall descends.
        val rise = VibrationWaveform.amplitudes(
            VibrationSpec(preset = VibrationPreset.RISE),
        )!!.filter { it > 0 }
        assertEquals(rise.sorted(), rise)
        val fall = VibrationWaveform.amplitudes(
            VibrationSpec(preset = VibrationPreset.FALL),
        )!!.filter { it > 0 }
        assertEquals(fall.sortedDescending(), fall)
        // Repeat + gap + speed compose with presets.
        val repeated = VibrationWaveform.timings(
            VibrationSpec(
                preset = VibrationPreset.KNOCK,
                repeatCount = 2,
                repeatGapMs = 300,
                speedMultiplierPercent = 100,
            ),
        )!!
        val single = VibrationWaveform.timings(
            VibrationSpec(preset = VibrationPreset.KNOCK),
        )!!
        assertEquals(single.sum() * 2 + 300, repeated.sum())
    }

    @Test
    fun presetSpecRoundTripsAndOldJsonStillDecodes() {
        val spec = VibrationSpec(preset = VibrationPreset.HEARTBEAT, repeatCount = 2)
        val decoded = json.decodeFromString(
            VibrationSpec.serializer(),
            json.encodeToString(VibrationSpec.serializer(), spec),
        )
        assertEquals(spec.sanitized(), decoded.sanitized())
        val old = json.decodeFromString(
            VibrationSpec.serializer(),
            """{"pattern":"DOUBLE","repeatCount":1,"repeatGapMs":300,"timeScalePercent":50}""",
        )
        assertNull(old.preset)
        assertEquals(200, old.speedPercent())
    }
}
