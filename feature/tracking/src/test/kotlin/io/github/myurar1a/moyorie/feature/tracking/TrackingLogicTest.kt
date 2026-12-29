package io.github.myurar1a.moyorie.feature.tracking

import android.app.NotificationManager
import android.app.usage.UsageEvents
import android.content.Context
import androidx.core.content.ContextCompat
import androidx.test.core.app.ApplicationProvider
import io.github.myurar1a.moyorie.core.location.LocationFix
import io.github.myurar1a.moyorie.core.location.LocationStreamConfig
import io.github.myurar1a.moyorie.core.model.AppSettings
import io.github.myurar1a.moyorie.core.model.TtsTargetFilter
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class TrackingLogicTest {

    @Test
    fun targetAlertHysteresisEnteringJitterExitAndCooldown() {
        // r=500 -> rearm = max(625, 600) = 625m
        assertEquals(625f, TargetAlertEvaluator.rearmRadiusMeters(500), 0.01f)
        // r=200 -> rearm = max(250, 300) = 300m
        assertEquals(300f, TargetAlertEvaluator.rearmRadiusMeters(200), 0.01f)

        // 1. Entering inside radius fires once
        val enter = TargetAlertEvaluator.evaluate(null, true, 490.0, 500, 100_000L)
        assertTrue(enter.shouldFire)
        assertTrue(enter.nextState.isInside)

        // 2. Jitter around boundary (550m < 625m) stays inside and does not fire or rearm
        val jitter = TargetAlertEvaluator.evaluate(enter.nextState, true, 550.0, 500, 120_000L)
        assertFalse(jitter.shouldFire)
        assertTrue(jitter.nextState.isInside)

        // 3. Exit beyond rearm radius (630m >= 625m) rearms without firing
        val exit = TargetAlertEvaluator.evaluate(jitter.nextState, true, 630.0, 500, 130_000L)
        assertFalse(exit.shouldFire)
        assertFalse(exit.nextState.isInside)

        // 4. Re-entering within 60s cooldown does NOT fire
        val tooSoon = TargetAlertEvaluator.evaluate(exit.nextState, true, 450.0, 500, 150_000L)
        assertFalse(tooSoon.shouldFire)
        assertFalse(tooSoon.nextState.isInside)

        // 5. Re-entering after 60s cooldown DOES fire again
        val refire = TargetAlertEvaluator.evaluate(tooSoon.nextState, true, 450.0, 500, 160_000L)
        assertTrue(refire.shouldFire)
        assertTrue(refire.nextState.isInside)
    }

    @Test
    fun stationNotificationCooldownRespectsMinutesAndReset() {
        val tracker = StationNotificationCooldownTracker()
        assertTrue(tracker.shouldNotify("1", 0L, cooldownMinutes = 5))
        tracker.recordNotified("1", 10_000L)
        assertFalse(tracker.shouldNotify("1", 10_000L + 4 * 60_000L, cooldownMinutes = 5))
        assertTrue(tracker.shouldNotify("1", 10_000L + 5 * 60_000L, cooldownMinutes = 5))
        assertTrue(tracker.shouldNotify("2", 10_000L, cooldownMinutes = 5))
        // cooldownMinutes = 0 always re-notifies even immediately on the same station
        assertTrue(tracker.shouldNotify("1", 10_001L, cooldownMinutes = 0))
        tracker.reset()
        assertTrue(tracker.shouldNotify("1", 11_000L, cooldownMinutes = 5))
    }

    @Test
    fun ttsSpeechPolicyHonorsFilterTargetAlwaysAndRestrictions() {
        val all = AppSettings(ttsEnabled = true, ttsTargetFilter = TtsTargetFilter.ALL)
        assertTrue(TtsSpeechPolicy.shouldSpeakNearestStation(all, isAccessed = true, false, false))
        assertFalse(TtsSpeechPolicy.shouldSpeakNearestStation(all, isAccessed = false, true, false))
        assertFalse(TtsSpeechPolicy.shouldSpeakNearestStation(all, isAccessed = false, false, true))

        val unaccessedOnly = AppSettings(ttsEnabled = true, ttsTargetFilter = TtsTargetFilter.UNACCESSED_ONLY)
        assertTrue(TtsSpeechPolicy.shouldSpeakNearestStation(unaccessedOnly, isAccessed = false, false, false))
        assertFalse(TtsSpeechPolicy.shouldSpeakNearestStation(unaccessedOnly, isAccessed = true, false, false))

        val targetOnly = AppSettings(ttsEnabled = true, ttsTargetFilter = TtsTargetFilter.TARGET_ONLY, ttsAlwaysReadTargetAlert = false)
        assertFalse(TtsSpeechPolicy.shouldSpeakNearestStation(targetOnly, isAccessed = false, false, false))
        assertTrue(TtsSpeechPolicy.shouldSpeakTargetAlert(targetOnly, false, false))

        val unaccessedAlwaysTarget = AppSettings(ttsEnabled = true, ttsTargetFilter = TtsTargetFilter.UNACCESSED_ONLY, ttsAlwaysReadTargetAlert = true)
        assertTrue(TtsSpeechPolicy.shouldSpeakTargetAlert(unaccessedAlwaysTarget, false, false))
        assertFalse(TtsSpeechPolicy.shouldSpeakTargetAlert(unaccessedAlwaysTarget, isAudioHardeningRestricted = true, false))

        val kana = TtsSpeechPolicy.formatStationUtterance("函館", "はこだて", preferKana = true, isTargetAlert = false, distanceMeters = 320.4)
        assertTrue(kana.contains("はこだて"))
        assertTrue(kana.contains("320メートル"))
    }

    @Test
    fun trackLogFilterIsDecoupledFromNearestStationMatching() {
        val filter = TrackLogFilter()
        val settings = AppSettings(
            trackLogEnabled = true,
            trackLogAccuracyFilterMeters = 50f,
            trackLogMinIntervalMs = 5_000L,
            trackLogMinDistanceMeters = 20f,
        )
        // Bad accuracy rejected
        assertFalse(filter.shouldRecord(LocationFix(35.0, 139.0, 120f, 1L, timeMs = 1_000L), settings))
        // First valid accepted
        assertTrue(filter.shouldRecord(LocationFix(35.0, 139.0, 10f, 2L, timeMs = 2_000L), settings))
        // Too soon rejected
        assertFalse(filter.shouldRecord(LocationFix(35.001, 139.0, 10f, 3L, timeMs = 4_000L), settings))
        // Interval ok, distance too short rejected
        assertFalse(filter.shouldRecord(LocationFix(35.00001, 139.0, 10f, 4L, timeMs = 10_000L), settings))
        // Both interval & distance ok accepted
        assertTrue(filter.shouldRecord(LocationFix(35.001, 139.0, 10f, 5L, timeMs = 10_000L), settings))
    }

    @Test
    fun foregroundAppMonitorFoldsEventsAndResetsOnScreenOff() {
        val events = listOf(
            ForegroundEventSample("com.example.game", UsageEvents.Event.ACTIVITY_RESUMED, 1000L),
            ForegroundEventSample("com.example.other", UsageEvents.Event.ACTIVITY_RESUMED, 2000L),
            ForegroundEventSample("com.example.other", UsageEvents.Event.ACTIVITY_PAUSED, 3000L),
        )
        assertEquals("com.example.other", ForegroundAppMonitor.foldForegroundPackage(null, events.take(2)))
        assertNull(ForegroundAppMonitor.foldForegroundPackage(null, events))

        val context = ApplicationProvider.getApplicationContext<Context>()
        val monitor = ForegroundAppMonitor(context)
        monitor.onScreenOff()
        assertFalse(monitor.isTargetAppForeground(setOf("com.example.game")))
    }

    @Test
    fun locationStreamConfigAndNotificationChannels() {
        assertEquals(100L, LocationStreamConfig(minIntervalMs = 200L).minUpdateIntervalMs())
        assertEquals(250L, LocationStreamConfig(minIntervalMs = 500L).minUpdateIntervalMs())
        assertEquals(1_500L, LocationStreamConfig(minIntervalMs = 3_000L).minUpdateIntervalMs())

        val context = ApplicationProvider.getApplicationContext<Context>()
        TrackingNotifications.ensureChannels(context)
        val nm = ContextCompat.getSystemService(context, NotificationManager::class.java)!!
        val ids = nm.notificationChannels.map { it.id }.toSet()
        assertTrue(TrackingNotifications.CHANNEL_ONGOING in ids)
        assertTrue(TrackingNotifications.CHANNEL_UNACCESSED in ids)
        assertTrue(TrackingNotifications.CHANNEL_ACCESSED in ids)
        assertTrue(TrackingNotifications.CHANNEL_TARGET_ALERT in ids)
        assertTrue(TrackingNotifications.CHANNEL_SYSTEM_ALERTS in ids)
    }

    @Test
    fun foregroundAppMonitorFoldSortsByTimestamp() {
        // Out-of-order delivery must not resurrect a paused app.
        val shuffled = listOf(
            ForegroundEventSample("com.example.game", UsageEvents.Event.ACTIVITY_PAUSED, 3000L),
            ForegroundEventSample("com.example.game", UsageEvents.Event.ACTIVITY_RESUMED, 1000L),
            ForegroundEventSample("com.example.other", UsageEvents.Event.ACTIVITY_RESUMED, 2000L),
        )
        assertEquals(
            "com.example.other",
            ForegroundAppMonitor.foldForegroundPackage(null, shuffled),
        )
        // Long-foreground target: a single old RESUMED with no later events
        // remains the foreground package (initial lookback must find it).
        val longForeground = listOf(
            ForegroundEventSample("com.example.game", UsageEvents.Event.ACTIVITY_RESUMED, 1000L),
        )
        assertEquals(
            "com.example.game",
            ForegroundAppMonitor.foldForegroundPackage(null, longForeground),
        )
    }
}
