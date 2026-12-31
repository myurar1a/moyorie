package io.github.myurar1a.moyorie.feature.tracking

import io.github.myurar1a.moyorie.core.model.AppSettings
import io.github.myurar1a.moyorie.core.model.ReNotifyMode
import kotlin.random.Random

/** What the service must do with the pending re-notify timer on a fix commit. */
enum class ReNotifyArmAction {
    /** Cancel any pending timer and arm a fresh one for the current station. */
    ARM,

    /** Keep the pending timer untouched (same station, same generation). */
    KEEP,

    /** Cancel the pending timer and do not arm a new one. */
    CANCEL,
}

/**
 * Pure decision logic for the repeating re-notify timer.
 *
 * Semantics (UX redesign, user decision overriding the original one-shot
 * design): while the same station stays nearest, the notification repeats
 * every interval. [ReNotifyMode.FIXED] uses a fixed interval;
 * [ReNotifyMode.RANDOM] draws a fresh interval from the configured
 * lower..upper minute range on every arm, so consecutive repeats use
 * independently drawn intervals. [ReNotifyMode.OFF] disables the timer.
 *
 * This is deliberately separate from the per-station notification cooldown
 * (`reNotifyCooldownMinutes`): the cooldown suppresses fix-driven
 * notifications, while this timer actively re-notifies after the interval
 * even if no further fix arrives (e.g. standing still).
 *
 * All functions are pure; the random source is injected so tests can drive
 * the draw deterministically. Out-of-range restored settings are clamped
 * here (settings can be restored from a backup without passing the UI).
 */
object ReNotifyPolicy {
    const val MIN_MINUTES = 1
    const val MAX_MINUTES = 120
    const val MIN_SECONDS = 1
    const val MAX_SECONDS = 120 * 60

    /** Fixed reminder interval clamped to 1s..120min (UX round 4). */
    fun resolveFixedSeconds(rawSeconds: Int): Int =
        rawSeconds.coerceIn(MIN_SECONDS, MAX_SECONDS)

    fun isValidRandomRangeSeconds(minSeconds: Int, maxSeconds: Int): Boolean =
        minSeconds >= MIN_SECONDS && maxSeconds > minSeconds &&
            maxSeconds <= MAX_SECONDS

    /** Clamps a random seconds range into a drawable min<max range. */
    fun resolveRandomRangeSeconds(minSeconds: Int, maxSeconds: Int): IntRange {
        val lower = minSeconds.coerceIn(MIN_SECONDS, MAX_SECONDS - 1)
        val upper = maxSeconds.coerceIn(lower + 1, MAX_SECONDS)
        return lower..upper
    }

    /** Next reminder interval in seconds, or null when OFF. */
    fun nextDelaySeconds(
        mode: ReNotifyMode,
        fixedSeconds: Int,
        randomMinSeconds: Int,
        randomMaxSeconds: Int,
        drawBounded: (bound: Int) -> Int,
    ): Int? = when (mode) {
        ReNotifyMode.OFF -> null
        ReNotifyMode.FIXED -> resolveFixedSeconds(fixedSeconds)
        ReNotifyMode.RANDOM -> {
            val range = resolveRandomRangeSeconds(randomMinSeconds, randomMaxSeconds)
            val span = range.last - range.first + 1
            range.first + drawBounded(span).coerceIn(0, span - 1)
        }
    }

    fun nextDelaySeconds(settings: AppSettings, random: Random): Int? {
        val range = settings.reNotifyRandomSecondsResolved()
        return nextDelaySeconds(
            mode = settings.reNotifyMode,
            fixedSeconds = settings.reNotifyFixedSecondsResolved(),
            randomMinSeconds = range.first,
            randomMaxSeconds = range.last,
            drawBounded = { bound -> random.nextInt(bound) },
        )
    }

    /** Fixed interval clamped to the supported 1..120 minute range. */
    fun resolveFixedMinutes(rawMinutes: Int): Int =
        rawMinutes.coerceIn(MIN_MINUTES, MAX_MINUTES)

    /**
     * Whether a random range is valid as configured: lower bound at least
     * [MIN_MINUTES], upper bound strictly greater than the lower bound and
     * at most [MAX_MINUTES]. UI validation should use this; the draw path
     * additionally clamps via [resolveRandomRange] so a restored invalid
     * range still produces a sane interval instead of crashing.
     */
    fun isValidRandomRange(minMinutes: Int, maxMinutes: Int): Boolean =
        minMinutes >= MIN_MINUTES && maxMinutes > minMinutes && maxMinutes <= MAX_MINUTES

    /**
     * Clamps a (possibly invalid) random range into a drawable inclusive
     * range inside [MIN_MINUTES]..[MAX_MINUTES] with lower < upper.
     * Examples: (3, 8) -> 3..8, (0, 0) -> 1..2, (8, 3) -> 8..9,
     * (200, 300) -> 119..120.
     */
    fun resolveRandomRange(minMinutes: Int, maxMinutes: Int): IntRange {
        val lower = minMinutes.coerceIn(MIN_MINUTES, MAX_MINUTES - 1)
        val upper = maxMinutes.coerceIn(lower + 1, MAX_MINUTES)
        return lower..upper
    }

    /**
     * Next repeat interval in minutes, or null when the timer is OFF.
     * [drawBounded] must return a value in `0 until bound`; it is only
     * consulted in [ReNotifyMode.RANDOM] mode, once per call, so every arm
     * (including the re-arm after a firing) draws again.
     */
    fun nextDelayMinutes(
        mode: ReNotifyMode,
        fixedMinutes: Int,
        randomMinMinutes: Int,
        randomMaxMinutes: Int,
        drawBounded: (bound: Int) -> Int,
    ): Int? = when (mode) {
        ReNotifyMode.OFF -> null
        ReNotifyMode.FIXED -> resolveFixedMinutes(fixedMinutes)
        ReNotifyMode.RANDOM -> {
            val range = resolveRandomRange(randomMinMinutes, randomMaxMinutes)
            val span = range.last - range.first + 1
            range.first + drawBounded(span).coerceIn(0, span - 1)
        }
    }

    /** [nextDelayMinutes] with an injected [Random] source. */
    fun nextDelayMinutes(settings: AppSettings, random: Random): Int? = nextDelayMinutes(
        mode = settings.reNotifyMode,
        fixedMinutes = settings.reNotifyFixedMinutes,
        randomMinMinutes = settings.reNotifyRandomMinMinutes,
        randomMaxMinutes = settings.reNotifyRandomMaxMinutes,
        drawBounded = { bound -> random.nextInt(bound) },
    )

    /**
     * Arm/keep/cancel decision for a fix commit.
     *
     * - OFF always cancels (the settings collector also cancels immediately
     *   when the mode is switched OFF, without waiting for a fix).
     * - A station change always re-arms for the new station, even when the
     *   change notification itself was suppressed by the cooldown.
     * - Same station with a live pending timer for this station and
     *   generation keeps it: continued fixes must not reset the interval,
     *   and interval setting changes only apply from the next arm.
     * - Same station without a usable pending timer re-arms. This covers
     *   the first fix after Resume (Pause discarded the timer), the first
     *   fix after the mode was switched ON mid-stay, and a pending timer
     *   orphaned by a generation advance (location stream resubscription).
     */
    fun decideOnFix(
        mode: ReNotifyMode,
        stationChanged: Boolean,
        newStationId: String,
        pendingStationId: String?,
        pendingGeneration: Long?,
        currentGeneration: Long,
        pendingSurvivedPause: Boolean = false,
    ): ReNotifyArmAction = when {
        mode == ReNotifyMode.OFF -> ReNotifyArmAction.CANCEL
        // Station changed across a pause/resume: discard the old
        // pending timer; the change notification takes priority and
        // the fresh arm prevents a double firing.
        stationChanged -> ReNotifyArmAction.ARM
        pendingStationId == null || pendingGeneration == null -> ReNotifyArmAction.ARM
        pendingStationId != newStationId -> ReNotifyArmAction.ARM
        // A timer that kept running through the pause keeps its
        // remaining time across the resume generation advance.
        pendingGeneration != currentGeneration && !pendingSurvivedPause ->
            ReNotifyArmAction.ARM
        else -> ReNotifyArmAction.KEEP
    }

    /**
     * Fire-time revalidation: the timer only notifies while tracking is
     * Running, the session generation is unchanged since arming, the armed
     * station is still the nearest station, and the mode has not been
     * switched OFF. A FIXED<->RANDOM switch does not stop a pending timer;
     * it applies from the next arm.
     */
    fun shouldFire(
        mode: ReNotifyMode,
        isRunning: Boolean,
        pendingStationId: String,
        currentNearestStationId: String?,
        pendingGeneration: Long,
        currentGeneration: Long,
        isPaused: Boolean = false,
        continueDuringPause: Boolean = false,
    ): Boolean =
        mode != ReNotifyMode.OFF &&
            (isRunning || (isPaused && continueDuringPause)) &&
            pendingGeneration == currentGeneration &&
            pendingStationId == currentNearestStationId

    /** Whole minutes since the station became nearest, at least 1. */
    fun elapsedMinutes(stationSinceMs: Long, nowMs: Long): Long {
        if (stationSinceMs <= 0L) return 1L
        return ((nowMs - stationSinceMs) / 60_000L).coerceAtLeast(1L)
    }
}
