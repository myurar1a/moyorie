package io.github.myurar1a.moyorie.feature.tracking

import io.github.myurar1a.moyorie.core.location.LocationFix
import io.github.myurar1a.moyorie.core.model.AppSettings
import io.github.myurar1a.moyorie.core.model.BannerColorPolicy
import io.github.myurar1a.moyorie.core.model.NewStationState
import io.github.myurar1a.moyorie.feature.tracking.overlay.BannerLayoutPolicy
import io.github.myurar1a.moyorie.feature.tracking.overlay.MINI_HUD_AVAILABLE
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class NotificationPolicyTest {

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

    @Test
    fun bannerTextColorFollowsBackgroundContrast() {
        assertEquals(
            BannerColorPolicy.TEXT_ON_LIGHT_ARGB,
            BannerColorPolicy.textColorArgbForBackground(0xFFFFFFFFL),
        )
        assertEquals(
            BannerColorPolicy.TEXT_ON_DARK_ARGB,
            BannerColorPolicy.textColorArgbForBackground(0xFF000000L),
        )
        assertEquals(
            BannerColorPolicy.TEXT_ON_DARK_ARGB,
            BannerColorPolicy.textColorArgbForBackground(0xFF455A64L),
        )
        assertEquals(
            BannerColorPolicy.TEXT_ON_LIGHT_ARGB,
            BannerColorPolicy.textColorArgbForBackground(0xFFFDD835L),
        )
    }

    @Test
    fun bannerSuppressedOnExploreTabButShownOnOtherTabs() {
        // Foreground + explore tab: suppressed even without fullscreen.
        assertTrue(BannerSuppressionPolicy.shouldSuppressBanner(true, false, true))
        // Foreground + records/settings tab: banner shows.
        assertFalse(BannerSuppressionPolicy.shouldSuppressBanner(true, false, false))
        // Background: banner shows regardless of tab/fullscreen.
        assertFalse(BannerSuppressionPolicy.shouldSuppressBanner(false, true, true))
        // Foreground + fullscreen: still suppressed (previous rule).
        assertTrue(BannerSuppressionPolicy.shouldSuppressBanner(true, true, false))
    }

    @Test
    fun stationBadgeAndChannelFollowNewStationState() {
        assertEquals("赤新", TrackingNotifications.badgeLabel(false, NewStationState.RED_CANDIDATE))
        assertEquals("黄新", TrackingNotifications.badgeLabel(true, NewStationState.YELLOW_CANDIDATE))
        assertEquals("今日新", TrackingNotifications.badgeLabel(true, NewStationState.TODAY_CANDIDATE))
        assertEquals("済", TrackingNotifications.badgeLabel(true, NewStationState.ACCESSED_TODAY))
        assertEquals("済", TrackingNotifications.badgeLabel(true, NewStationState.ACCESSED_UNKNOWN_DATE))
        assertEquals("未アクセス", TrackingNotifications.badgeLabel(false, null))

        // Candidates always alert on the unaccessed channel, even when
        // just auto-recorded (isAccessed=true) with distinct notifications.
        for (state in listOf(
            NewStationState.RED_CANDIDATE,
            NewStationState.YELLOW_CANDIDATE,
            NewStationState.TODAY_CANDIDATE,
        )) {
            assertEquals(
                TrackingNotifications.CHANNEL_UNACCESSED,
                TrackingNotifications.stationChannelId(true, true, state),
            )
        }
        assertEquals(
            TrackingNotifications.CHANNEL_ACCESSED,
            TrackingNotifications.stationChannelId(true, true, NewStationState.ACCESSED_TODAY),
        )
        assertEquals(
            TrackingNotifications.CHANNEL_UNACCESSED,
            TrackingNotifications.stationChannelId(true, false, NewStationState.ACCESSED_TODAY),
        )
        assertEquals(
            TrackingNotifications.CHANNEL_UNACCESSED,
            TrackingNotifications.stationChannelId(false, true, null),
        )
    }

    @Test
    fun bannerWidthAndAlphaClampToSettingRanges() {
        assertEquals(1080, BannerLayoutPolicy.widthPx(1080, 100))
        assertEquals(540, BannerLayoutPolicy.widthPx(1080, 50))
        assertEquals(810, BannerLayoutPolicy.widthPx(1080, 75))
        // Out-of-range restored values clamp to 50..100 / 20..100.
        assertEquals(540, BannerLayoutPolicy.widthPx(1080, 10))
        assertEquals(1080, BannerLayoutPolicy.widthPx(1080, 200))
        assertEquals(1f, BannerLayoutPolicy.backgroundAlpha(100), 0f)
        assertEquals(0.5f, BannerLayoutPolicy.backgroundAlpha(50), 0f)
        assertEquals(0.2f, BannerLayoutPolicy.backgroundAlpha(0), 0f)
        assertEquals(1f, BannerLayoutPolicy.backgroundAlpha(500), 0f)
    }

    @Test
    fun miniHudIsUnavailableRegardlessOfSavedSetting() {
        // Display gate only: the saved miniHudEnabled value is preserved,
        // but syncMiniHud must not show while this is false.
        assertFalse(MINI_HUD_AVAILABLE)
        assertTrue(AppSettings(miniHudEnabled = true).miniHudEnabled)
    }
}
