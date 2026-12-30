package io.github.myurar1a.moyorie.core.model

import java.time.Instant
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId

/**
 * Red/yellow/today "new station" classification, estimated from moyorie's
 * own access records (not the game's records).
 *
 * - RED: never accessed (first access ever).
 * - YELLOW: first access in the current calendar month (resets on the 1st
 *   at 00:00; reconnect access does not count in the game, which moyorie
 *   cannot observe, so this stays an estimate).
 * - TODAY: first access today (resets daily at 00:00), but already
 *   accessed earlier this month.
 * Month/day boundaries are fixed to Asia/Tokyo.
 */
enum class NewStationState {
    /** Never accessed: accessing now would be a red new station. */
    RED_CANDIDATE,

    /** Accessed before, but not this month: yellow candidate. */
    YELLOW_CANDIDATE,

    /** Accessed this month, but not today: today-new candidate. */
    TODAY_CANDIDATE,

    /** Already accessed today. */
    ACCESSED_TODAY,

    /** Accessed at an unknown date (CSV import without datetime). */
    ACCESSED_UNKNOWN_DATE,
}

/** The new-station event an access right now would produce, if any. */
enum class NewStationEvent {
    RED,
    YELLOW,
    TODAY,
    NONE,
}

/** Minimal access facts needed for classification. 0 = unknown datetime. */
data class AccessFacts(
    val firstAccessedAtMs: Long,
    val lastAccessedAtMs: Long,
)

object NewStationClassifier {
    val ZONE: ZoneId = ZoneId.of("Asia/Tokyo")

    fun stateAt(facts: AccessFacts?, nowMs: Long): NewStationState {
        if (facts == null) return NewStationState.RED_CANDIDATE
        val last = facts.lastAccessedAtMs
        if (last <= 0L) return NewStationState.ACCESSED_UNKNOWN_DATE
        val nowDate = Instant.ofEpochMilli(nowMs).atZone(ZONE).toLocalDate()
        val lastDate = Instant.ofEpochMilli(last).atZone(ZONE).toLocalDate()
        return when {
            lastDate == nowDate -> NewStationState.ACCESSED_TODAY
            YearMonth.from(lastDate) == YearMonth.from(nowDate) ->
                NewStationState.TODAY_CANDIDATE
            else -> NewStationState.YELLOW_CANDIDATE
        }
    }

    /** Event produced by accessing a station in [state] right now. */
    fun eventFor(state: NewStationState): NewStationEvent = when (state) {
        NewStationState.RED_CANDIDATE -> NewStationEvent.RED
        NewStationState.YELLOW_CANDIDATE -> NewStationEvent.YELLOW
        NewStationState.TODAY_CANDIDATE -> NewStationEvent.TODAY
        NewStationState.ACCESSED_TODAY,
        NewStationState.ACCESSED_UNKNOWN_DATE -> NewStationEvent.NONE
    }

    fun eventAt(facts: AccessFacts?, nowMs: Long): NewStationEvent =
        eventFor(stateAt(facts, nowMs))

    /** "yyyy-MM" key for the monthly access table, Asia/Tokyo. */
    fun yearMonthKey(epochMs: Long): String =
        YearMonth.from(Instant.ofEpochMilli(epochMs).atZone(ZONE)).toString()

    fun todayKey(epochMs: Long): LocalDate =
        Instant.ofEpochMilli(epochMs).atZone(ZONE).toLocalDate()

    /** Short badge label, or null when no badge should be shown. */
    fun badgeLabel(state: NewStationState): String? = when (state) {
        NewStationState.RED_CANDIDATE -> "赤新"
        NewStationState.YELLOW_CANDIDATE -> "黄新"
        NewStationState.TODAY_CANDIDATE -> "今日新"
        NewStationState.ACCESSED_TODAY -> "済"
        NewStationState.ACCESSED_UNKNOWN_DATE -> "済"
    }
}
