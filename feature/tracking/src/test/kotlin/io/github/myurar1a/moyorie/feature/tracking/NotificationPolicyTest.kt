package io.github.myurar1a.moyorie.feature.tracking

import io.github.myurar1a.moyorie.core.location.LocationFix
import io.github.myurar1a.moyorie.core.model.AppSettings
import io.github.myurar1a.moyorie.core.model.VibrationPattern
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class NotificationPolicyTest {

    @Test
    fun vibrationFiresOnNotificationUnlessNoneOrSuppressed() {
        // Default pattern vibrates on a notification.
        assertTrue(
            VibrationPolicy.shouldVibrate(
                VibrationPattern.DOUBLE,
                isSuppressedByForegroundApp = false,
            ),
        )
        // Target-app suppression silences vibration with sound/TTS.
        assertFalse(
            VibrationPolicy.shouldVibrate(
                VibrationPattern.DOUBLE,
                isSuppressedByForegroundApp = true,
            ),
        )
        // NONE never vibrates. Notification permission is not an input:
        // vibration plays even when notifications cannot be posted.
        assertFalse(
            VibrationPolicy.shouldVibrate(
                VibrationPattern.NONE,
                isSuppressedByForegroundApp = false,
            ),
        )
        for (pattern in VibrationPattern.entries) {
            if (pattern == VibrationPattern.NONE) continue
            assertTrue(
                VibrationPolicy.shouldVibrate(pattern, isSuppressedByForegroundApp = false),
            )
        }
    }

    @Test
    fun vibrationTestPlaybackIgnoresSuppressionButNotNone() {
        assertTrue(
            VibrationPolicy.shouldVibrate(
                VibrationPattern.DOUBLE,
                isSuppressedByForegroundApp = true,
                isTestPlayback = true,
            ),
        )
        assertFalse(
            VibrationPolicy.shouldVibrate(
                VibrationPattern.NONE,
                isSuppressedByForegroundApp = false,
                isTestPlayback = true,
            ),
        )
    }

    @Test
    fun vibrationWaveformsMatchPatterns() {
        assertNull(VibrationPolicy.waveformTimings(VibrationPattern.NONE))
        assertArrayEquals(
            longArrayOf(0L, 80L),
            VibrationPolicy.waveformTimings(VibrationPattern.SHORT),
        )
        assertArrayEquals(
            longArrayOf(0L, 80L, 120L, 80L),
            VibrationPolicy.waveformTimings(VibrationPattern.DOUBLE),
        )
        assertArrayEquals(
            longArrayOf(0L, 400L),
            VibrationPolicy.waveformTimings(VibrationPattern.LONG),
        )
        assertArrayEquals(
            longArrayOf(0L, 60L, 100L, 60L, 100L, 60L),
            VibrationPolicy.waveformTimings(VibrationPattern.TRIPLE),
        )
    }

    @Test
    fun bannerSuppressedOnlyWhenForegroundAndFullscreen() {
        assertTrue(BannerSuppressionPolicy.shouldSuppressBanner(true, true))
        assertFalse(BannerSuppressionPolicy.shouldSuppressBanner(true, false))
        assertFalse(BannerSuppressionPolicy.shouldSuppressBanner(false, true))
        assertFalse(BannerSuppressionPolicy.shouldSuppressBanner(false, false))

        val holder = AppDisplayStateHolder()
        assertFalse(holder.shouldSuppressBanner())
        holder.setFullscreen(true)
        assertFalse("fullscreen alone (background) must not suppress", holder.shouldSuppressBanner())
        holder.setAppInForeground(true)
        assertTrue(holder.shouldSuppressBanner())
        holder.setAppInForeground(false)
        assertFalse(holder.shouldSuppressBanner())
        holder.update(isAppInForeground = true, isFullscreen = true)
        assertTrue(holder.state.value.shouldSuppressBanner)
        holder.setFullscreen(false)
        assertFalse(holder.shouldSuppressBanner())
    }

    @Test
    fun trackLogIntervalSyncResolvesToLocationInterval() {
        val base = AppSettings(
            minIntervalMs = 3_000L,
            trackLogMinIntervalMs = 5_000L,
            trackLogSyncIntervalWithLocation = false,
        )
        assertEquals(5_000L, TrackLogIntervalPolicy.effectiveMinIntervalMs(base))
        assertEquals(
            3_000L,
            TrackLogIntervalPolicy.effectiveMinIntervalMs(
                base.copy(trackLogSyncIntervalWithLocation = true),
            ),
        )
        // Sub-second location intervals carry over as-is when synced.
        assertEquals(
            200L,
            TrackLogIntervalPolicy.effectiveMinIntervalMs(
                base.copy(minIntervalMs = 200L, trackLogSyncIntervalWithLocation = true),
            ),
        )
    }

    @Test
    fun trackLogFilterUsesSyncedIntervalForRecordingDecision() {
        val settings = AppSettings(
            minIntervalMs = 3_000L,
            trackLogEnabled = true,
            trackLogAccuracyFilterMeters = 50f,
            trackLogMinIntervalMs = 60_000L,
            trackLogMinDistanceMeters = 20f,
            trackLogSyncIntervalWithLocation = true,
        )
        val filter = TrackLogFilter()
        assertTrue(filter.shouldRecord(LocationFix(35.0, 139.0, 10f, 1L, timeMs = 0L), settings))
        // 3s later and far enough: recorded under the synced 3s interval,
        // even though the dedicated track-log interval is 60s.
        assertTrue(
            filter.shouldRecord(LocationFix(35.001, 139.0, 10f, 2L, timeMs = 3_000L), settings),
        )
        // Distance filter still applies independently of the sync.
        assertFalse(
            filter.shouldRecord(LocationFix(35.00101, 139.0, 10f, 3L, timeMs = 9_000L), settings),
        )

        // With sync OFF the dedicated 60s interval rejects the same fix.
        val unsynced = settings.copy(trackLogSyncIntervalWithLocation = false)
        val unsyncedFilter = TrackLogFilter()
        assertTrue(
            unsyncedFilter.shouldRecord(LocationFix(35.0, 139.0, 10f, 1L, timeMs = 0L), unsynced),
        )
        assertFalse(
            unsyncedFilter.shouldRecord(
                LocationFix(35.001, 139.0, 10f, 2L, timeMs = 3_000L),
                unsynced,
            ),
        )
    }
}
