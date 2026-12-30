package io.github.myurar1a.moyorie.feature.records

import io.github.myurar1a.moyorie.core.database.user.StationAccessEntity
import io.github.myurar1a.moyorie.core.model.AccessFacts
import io.github.myurar1a.moyorie.core.model.NewStationClassifier

/**
 * Badge label for one access-history row, estimated from moyorie's own
 * records (not the game's records; reconnect access is unobservable).
 *
 * - Accessed today: the event today's access produced — 赤新 (first ever
 *   today), 黄新 (first access this month was today), 今日新 (accessed
 *   earlier this month and again today), or 済 when the first-access date
 *   is unknown so no event can be claimed.
 * - Not accessed today: what accessing now would produce — 黄新 / 今日新,
 *   or 済 for an unknown access date.
 *
 * [currentMonthFirstAccessedAtMs] is the first access within the current
 * month from `station_access_months`, needed to tell 黄新 from 今日新.
 */
object NewStationBadges {
    fun badgeLabel(
        access: StationAccessEntity,
        currentMonthFirstAccessedAtMs: Long?,
        nowMs: Long,
    ): String {
        val facts = AccessFacts(access.firstAccessedAt, access.lastAccessedAt)
        val state = NewStationClassifier.stateAt(facts, nowMs)
        val candidate = NewStationClassifier.badgeLabel(state) ?: return "済"
        if (access.lastAccessedAt <= 0L) return "済"
        val accessedToday =
            NewStationClassifier.todayKey(access.lastAccessedAt) == NewStationClassifier.todayKey(nowMs)
        if (!accessedToday) return candidate

        val first = access.firstAccessedAt
        if (first <= 0L) return "済"
        if (NewStationClassifier.todayKey(first) == NewStationClassifier.todayKey(nowMs)) return "赤新"
        val firstMonth = NewStationClassifier.yearMonthKey(first)
        val currentMonth = NewStationClassifier.yearMonthKey(nowMs)
        if (firstMonth < currentMonth) {
            val monthFirst = currentMonthFirstAccessedAtMs
            return if (monthFirst != null &&
                NewStationClassifier.todayKey(monthFirst) == NewStationClassifier.todayKey(nowMs)
            ) {
                "黄新"
            } else {
                "今日新"
            }
        }
        // First accessed earlier this month, accessed again today.
        return "今日新"
    }
}
