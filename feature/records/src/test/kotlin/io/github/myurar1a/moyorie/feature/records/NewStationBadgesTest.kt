package io.github.myurar1a.moyorie.feature.records

import io.github.myurar1a.moyorie.core.database.user.StationAccessEntity
import io.github.myurar1a.moyorie.core.model.NewStationClassifier
import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.LocalDateTime

class NewStationBadgesTest {
    private fun jst(year: Int, month: Int, day: Int, hour: Int = 12): Long =
        LocalDateTime.of(year, month, day, hour, 0)
            .atZone(NewStationClassifier.ZONE).toInstant().toEpochMilli()

    private fun access(first: Long, last: Long) = StationAccessEntity(
        stationId = "1",
        firstAccessedAt = first,
        lastAccessedAt = last,
        accessCount = 1,
        accessSource = 0,
        stationNameSnapshot = "駅",
        lineNameSnapshot = "線",
        latSnapshot = 35.0,
        lngSnapshot = 139.0,
        updatedAt = last,
    )

    @Test
    fun badgeForTodaysEventAndNextCandidate() {
        val now = jst(2026, 12, 15)
        // First ever today -> red.
        assertEquals("赤新", NewStationBadges.badgeLabel(access(now, now), now, now))
        // First this month was today, accessed in November before -> yellow.
        assertEquals(
            "黄新",
            NewStationBadges.badgeLabel(access(jst(2026, 11, 20), now), now, now),
        )
        // Accessed earlier this month and again today -> today-new.
        assertEquals(
            "今日新",
            NewStationBadges.badgeLabel(access(jst(2026, 11, 20), now), jst(2026, 12, 3), now),
        )
        assertEquals(
            "今日新",
            NewStationBadges.badgeLabel(access(jst(2026, 12, 3), now), jst(2026, 12, 3), now),
        )
        // Not accessed today: candidate for the next access.
        assertEquals(
            "黄新",
            NewStationBadges.badgeLabel(access(jst(2026, 11, 20), jst(2026, 11, 20)), null, now),
        )
        assertEquals(
            "今日新",
            NewStationBadges.badgeLabel(access(jst(2026, 12, 3), jst(2026, 12, 3)), jst(2026, 12, 3), now),
        )
        // Unknown date -> done, no event claimed.
        assertEquals("済", NewStationBadges.badgeLabel(access(0L, 0L), null, now))
        assertEquals("済", NewStationBadges.badgeLabel(access(0L, now), now, now))
    }
}
