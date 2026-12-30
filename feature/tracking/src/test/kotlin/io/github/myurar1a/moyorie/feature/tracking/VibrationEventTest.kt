package io.github.myurar1a.moyorie.feature.tracking

import io.github.myurar1a.moyorie.core.model.AppSettings
import io.github.myurar1a.moyorie.core.model.NewStationEvent
import io.github.myurar1a.moyorie.core.model.NewStationState
import io.github.myurar1a.moyorie.core.model.VibrationEvent
import io.github.myurar1a.moyorie.core.model.VibrationPattern
import io.github.myurar1a.moyorie.core.model.VibrationSpec
import io.github.myurar1a.moyorie.core.model.VibrationWaveform
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.OffsetDateTime

class VibrationEventTest {

    private fun ms(iso: String): Long = OffsetDateTime.parse(iso).toInstant().toEpochMilli()

    // --- Waveform generation (pattern x count x gap x speed) ---

    @Test
    fun waveformCombinesPatternRepeatGapAndScale() {
        assertArrayEquals(
            longArrayOf(0L, 80L, 120L, 80L),
            VibrationWaveform.timings(VibrationSpec(VibrationPattern.DOUBLE, 1)),
        )
        assertArrayEquals(
            longArrayOf(0L, 80L, 300L, 80L, 300L, 80L),
            VibrationWaveform.timings(
                VibrationSpec(VibrationPattern.SHORT, repeatCount = 3, repeatGapMs = 300),
            ),
        )
        // TRIPLE at 50% speed, twice, 100ms gap.
        assertArrayEquals(
            longArrayOf(0L, 30L, 50L, 30L, 50L, 30L, 100L, 30L, 50L, 30L, 50L, 30L),
            VibrationWaveform.timings(
                VibrationSpec(
                    VibrationPattern.TRIPLE,
                    repeatCount = 2,
                    repeatGapMs = 100,
                    timeScalePercent = 50,
                ),
            ),
        )
        assertArrayEquals(
            longArrayOf(0L, 800L),
            VibrationWaveform.timings(
                VibrationSpec(VibrationPattern.LONG, 1, timeScalePercent = 200),
            ),
        )
        assertNull(
            VibrationWaveform.timings(VibrationSpec(VibrationPattern.NONE, repeatCount = 5)),
        )
    }

    @Test
    fun waveformClampsCountGapScaleAndTotalDuration() {
        // repeatCount clamps to 1..5.
        assertArrayEquals(
            longArrayOf(0L, 80L),
            VibrationWaveform.timings(VibrationSpec(VibrationPattern.SHORT, repeatCount = 0)),
        )
        val five = VibrationWaveform.timings(
            VibrationSpec(VibrationPattern.SHORT, repeatCount = 9, repeatGapMs = 100),
        )!!
        assertEquals(5, five.count { it == 80L })
        // repeatGapMs clamps to 100..1000.
        assertArrayEquals(
            longArrayOf(0L, 80L, 100L, 80L),
            VibrationWaveform.timings(
                VibrationSpec(VibrationPattern.SHORT, repeatCount = 2, repeatGapMs = 10),
            ),
        )
        assertArrayEquals(
            longArrayOf(0L, 80L, 1000L, 80L),
            VibrationWaveform.timings(
                VibrationSpec(VibrationPattern.SHORT, repeatCount = 2, repeatGapMs = 5_000),
            ),
        )
        // timeScalePercent clamps to 50..200.
        assertArrayEquals(
            longArrayOf(0L, 200L),
            VibrationWaveform.timings(
                VibrationSpec(VibrationPattern.LONG, 1, timeScalePercent = 10),
            ),
        )
        assertArrayEquals(
            longArrayOf(0L, 800L),
            VibrationWaveform.timings(
                VibrationSpec(VibrationPattern.LONG, 1, timeScalePercent = 999),
            ),
        )
        // Total duration never exceeds the cap even for the longest spec.
        val longest = VibrationWaveform.timings(
            VibrationSpec(
                VibrationPattern.LONG,
                repeatCount = 5,
                repeatGapMs = 1000,
                timeScalePercent = 200,
            ),
        )!!
        assertTrue(VibrationWaveform.totalDurationMs(longest) <= VibrationWaveform.MAX_TOTAL_MS)
    }

    @Test
    fun legacyRepeatPatternSanitizesToShort() {
        assertArrayEquals(
            longArrayOf(0L, 80L, 300L, 80L, 300L, 80L),
            VibrationWaveform.timings(VibrationSpec(VibrationPattern.REPEAT, repeatCount = 3)),
        )
    }

    // --- Legacy settings migration ---

    @Test
    fun legacyRepeatSettingMigratesToShortTimesCount() {
        val legacy = AppSettings(
            vibrationPattern = VibrationPattern.REPEAT,
            vibrationRepeatCount = 3,
        )
        val normalized = legacy.normalized()
        assertEquals(VibrationSpec(VibrationPattern.SHORT, 3), normalized.vibrationCommon)
        // Downgrade mirror never writes REPEAT back.
        assertEquals(VibrationPattern.SHORT, normalized.vibrationPattern)
        assertEquals(3, normalized.vibrationRepeatCount)
        // Event defaults are seeded on migration; today/nearest inherit.
        assertEquals(
            VibrationSpec.TARGET_APPROACH_DEFAULT,
            normalized.vibrationSpecFor(VibrationEvent.TARGET_APPROACH),
        )
        assertEquals(
            VibrationSpec.RED_NEW_DEFAULT,
            normalized.vibrationSpecFor(VibrationEvent.RED_NEW),
        )
        assertEquals(
            VibrationSpec.YELLOW_NEW_DEFAULT,
            normalized.vibrationSpecFor(VibrationEvent.YELLOW_NEW),
        )
        assertEquals(
            VibrationSpec.RE_NOTIFY_DEFAULT,
            normalized.vibrationSpecFor(VibrationEvent.RE_NOTIFY),
        )
        assertEquals(
            normalized.vibrationCommon,
            normalized.vibrationSpecFor(VibrationEvent.TODAY_NEW),
        )
        assertEquals(
            normalized.vibrationCommon,
            normalized.vibrationSpecFor(VibrationEvent.NEAREST_CHANGE),
        )
    }

    @Test
    fun legacyPlainPatternMigratesAndNormalizedIsIdempotent() {
        val legacy = AppSettings(
            vibrationPattern = VibrationPattern.LONG,
            vibrationRepeatCount = 4,
            bannerBackgroundAlphaPercent = 5,
            bannerWidthPercent = 200,
        )
        val once = legacy.normalized()
        assertEquals(VibrationSpec(VibrationPattern.LONG, 1), once.vibrationCommon)
        assertEquals(20, once.bannerBackgroundAlphaPercent)
        assertEquals(100, once.bannerWidthPercent)
        assertEquals(once, once.normalized())
        assertEquals(
            AppSettings(vibrationPattern = VibrationPattern.REPEAT, vibrationRepeatCount = 2)
                .normalized(),
            AppSettings(vibrationPattern = VibrationPattern.REPEAT, vibrationRepeatCount = 2)
                .normalized().normalized(),
        )
    }

    @Test
    fun normalizedSettingsKeepNullOverridesAsInherit() {
        val custom = AppSettings(
            vibrationCommon = VibrationSpec(VibrationPattern.TRIPLE, 2),
            vibrationRedNew = VibrationSpec(VibrationPattern.NONE, 1),
        ).normalized()
        // No migration defaults are injected once common is set.
        assertNull(custom.vibrationTargetApproach)
        assertEquals(
            VibrationSpec(VibrationPattern.TRIPLE, 2),
            custom.vibrationSpecFor(VibrationEvent.TARGET_APPROACH),
        )
        assertEquals(
            VibrationPattern.NONE,
            custom.vibrationSpecFor(VibrationEvent.RED_NEW).pattern,
        )
        assertEquals(custom, custom.normalized())
    }

    // --- Playback policy: master / suppression / NONE ---

    @Test
    fun masterOffAndSuppressionSilenceEveryEventIncludingRed() {
        val settings = AppSettings().normalized()
        for (event in VibrationEvent.entries) {
            assertTrue(
                VibrationPlaybackPolicy.shouldVibrate(settings, event, false),
            )
            assertFalse(
                "suppression must silence $event",
                VibrationPlaybackPolicy.shouldVibrate(settings, event, true),
            )
            assertFalse(
                "master OFF must silence $event",
                VibrationPlaybackPolicy.shouldVibrate(
                    settings.copy(vibrationEnabled = false),
                    event,
                    false,
                ),
            )
        }
        // NONE override silences only that event.
        val redNone = settings.copy(
            vibrationRedNew = VibrationSpec(VibrationPattern.NONE, 1),
        )
        assertFalse(VibrationPlaybackPolicy.shouldVibrate(redNone, VibrationEvent.RED_NEW, false))
        assertTrue(VibrationPlaybackPolicy.shouldVibrate(redNone, VibrationEvent.YELLOW_NEW, false))
        // Test playback bypasses master/suppression but not NONE.
        assertTrue(
            VibrationPlaybackPolicy.shouldVibrate(
                VibrationSpec(VibrationPattern.DOUBLE, 1),
                masterEnabled = false,
                isSuppressedByForegroundApp = true,
                isTestPlayback = true,
            ),
        )
        assertFalse(
            VibrationPlaybackPolicy.shouldVibrate(
                VibrationSpec(VibrationPattern.NONE, 1),
                masterEnabled = true,
                isSuppressedByForegroundApp = false,
                isTestPlayback = true,
            ),
        )
    }

    // --- Priority arbitration ---

    @Test
    fun arbiterDropsLowerAndEqualPriorityWhilePlaying() {
        val arbiter = VibrationArbiter()
        assertTrue(arbiter.tryAcquire(VibrationEvent.NEAREST_CHANGE, nowMs = 0L, durationMs = 1_000L))
        // Lower priority (re-notify) and equal priority are dropped, not queued.
        assertFalse(arbiter.tryAcquire(VibrationEvent.RE_NOTIFY, nowMs = 100L, durationMs = 500L))
        assertFalse(arbiter.tryAcquire(VibrationEvent.NEAREST_CHANGE, nowMs = 100L, durationMs = 500L))
        // Higher priority interrupts.
        assertTrue(arbiter.tryAcquire(VibrationEvent.RED_NEW, nowMs = 200L, durationMs = 1_000L))
        assertFalse(arbiter.tryAcquire(VibrationEvent.YELLOW_NEW, nowMs = 300L, durationMs = 500L))
        assertTrue(arbiter.tryAcquire(VibrationEvent.TARGET_APPROACH, nowMs = 300L, durationMs = 500L))
        // After the playing waveform ends, anything may play again.
        assertTrue(arbiter.tryAcquire(VibrationEvent.RE_NOTIFY, nowMs = 800L, durationMs = 500L))
        // Reset (cancel) frees arbitration immediately.
        arbiter.reset()
        assertTrue(arbiter.tryAcquire(VibrationEvent.RE_NOTIFY, nowMs = 900L, durationMs = 500L))
    }

    // --- Event selection ---

    @Test
    fun simultaneousEventsResolveToHighestPriorityOnly() {
        assertEquals(
            VibrationEvent.TARGET_APPROACH,
            VibrationEventSelector.forFix(
                targetAlertFired = true,
                stationNotificationFired = true,
                stationChanged = true,
                newStationEvent = NewStationEvent.RED,
            ),
        )
        assertEquals(
            VibrationEvent.RED_NEW,
            VibrationEventSelector.forFix(false, true, true, NewStationEvent.RED),
        )
        assertEquals(
            VibrationEvent.YELLOW_NEW,
            VibrationEventSelector.forFix(false, true, true, NewStationEvent.YELLOW),
        )
        assertEquals(
            VibrationEvent.TODAY_NEW,
            VibrationEventSelector.forFix(false, true, false, NewStationEvent.TODAY),
        )
        assertEquals(
            VibrationEvent.NEAREST_CHANGE,
            VibrationEventSelector.forFix(false, true, true, null),
        )
        // Same-station cooldown re-fire is a re-notify.
        assertEquals(
            VibrationEvent.RE_NOTIFY,
            VibrationEventSelector.forFix(false, true, false, null),
        )
        // Cooldown-suppressed change does not vibrate (flip-flop guard);
        // a target approach still does.
        assertNull(VibrationEventSelector.forFix(false, false, true, NewStationEvent.RED))
        assertEquals(
            VibrationEvent.TARGET_APPROACH,
            VibrationEventSelector.forFix(true, false, false, null),
        )
        assertNull(VibrationEventSelector.forFix(false, false, false, null))
    }

    @Test
    fun reNotifyTimerReclassificationOutranksPlainReNotify() {
        assertEquals(
            VibrationEvent.RE_NOTIFY,
            VibrationEventSelector.forReNotifyTimer(null),
        )
        assertEquals(
            VibrationEvent.YELLOW_NEW,
            VibrationEventSelector.forReNotifyTimer(NewStationEvent.YELLOW),
        )
        assertEquals(
            VibrationEvent.TODAY_NEW,
            VibrationEventSelector.forReNotifyTimer(NewStationEvent.TODAY),
        )
    }

    // --- Detection dedupe per stay / period ---

    @Test
    fun detectionConsumedOncePerStayAndPeriod() {
        val tracker = NewStationDetectionTracker()
        val jan15 = ms("2026-01-15T12:00:00+09:00")
        assertEquals(
            NewStationEvent.RED,
            tracker.consume("1", NewStationState.RED_CANDIDATE, jan15),
        )
        // Still a candidate (auto-record OFF): repeats do not replay RED.
        assertNull(tracker.consume("1", NewStationState.RED_CANDIDATE, jan15 + 300_000L))
        // Leaving and re-approaching detects again.
        tracker.onNearestStationChanged()
        assertEquals(
            NewStationEvent.RED,
            tracker.consume("1", NewStationState.RED_CANDIDATE, jan15 + 600_000L),
        )
        // Accessed states never detect.
        assertNull(tracker.consume("1", NewStationState.ACCESSED_TODAY, jan15))
        assertNull(tracker.consume("1", NewStationState.ACCESSED_UNKNOWN_DATE, jan15))
    }

    @Test
    fun monthAndDayBoundaryWhileStayingRedetect() {
        val tracker = NewStationDetectionTracker()
        // Yellow candidate in January, consumed once...
        assertEquals(
            NewStationEvent.YELLOW,
            tracker.consume("1", NewStationState.YELLOW_CANDIDATE, ms("2026-01-31T23:55:00+09:00")),
        )
        assertNull(
            tracker.consume("1", NewStationState.YELLOW_CANDIDATE, ms("2026-01-31T23:59:00+09:00")),
        )
        // ...and again after the month boundary while still staying.
        assertEquals(
            NewStationEvent.YELLOW,
            tracker.consume("1", NewStationState.YELLOW_CANDIDATE, ms("2026-02-01T00:05:00+09:00")),
        )
        // Today-new: once per day.
        val tracker2 = NewStationDetectionTracker()
        assertEquals(
            NewStationEvent.TODAY,
            tracker2.consume("2", NewStationState.TODAY_CANDIDATE, ms("2026-01-15T23:55:00+09:00")),
        )
        assertNull(
            tracker2.consume("2", NewStationState.TODAY_CANDIDATE, ms("2026-01-15T23:59:00+09:00")),
        )
        assertEquals(
            NewStationEvent.TODAY,
            tracker2.consume("2", NewStationState.TODAY_CANDIDATE, ms("2026-01-16T00:05:00+09:00")),
        )
    }
}
