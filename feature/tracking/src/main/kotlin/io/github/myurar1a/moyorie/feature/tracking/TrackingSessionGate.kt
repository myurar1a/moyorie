package io.github.myurar1a.moyorie.feature.tracking

import io.github.myurar1a.moyorie.core.model.TrackingState

/** Commands that can arrive at [TrackingForegroundService.onStartCommand]. */
enum class TrackingCommand {
    START,
    PAUSE,
    RESUME,
    STOP,
    REFRESH,
    SPEAK_TEST,
    DISMISS_MOVEMENT_PROMPT,
    UNKNOWN,
}

/** What the service must do for a (state, command) pair. Pure and unit-testable. */
enum class TrackingDecision {
    START_NEW,
    RESUME,
    PAUSE,
    STOP,
    REFRESH,
    SPEAK_TEST,
    DISMISS_MOVEMENT_PROMPT,
    IGNORE,

    /**
     * The command does not apply to a stopped session. The service instance was
     * only created to deliver this command (e.g. `startService` from a stale
     * notification action), so it must stop itself instead of lingering as a
     * non-foreground ghost that `START_STICKY` would later resurrect.
     */
    IGNORE_AND_STOP_SELF,
}

/**
 * Single transition table for the tracking state machine.
 *
 * Invariants:
 * - Only [TrackingCommand.START] from [TrackingState.Stopped] creates a session.
 * - Pause/resume/stop/refresh/speak-test never create a session; from
 *   [TrackingState.Stopped] they clean up the delivering service instance.
 * - A duplicate START while Paused resumes the existing session (pause state
 *   such as hysteresis/cooldowns is preserved); while Running it is a
 *   capability refresh, except a boot-triggered START which must never
 *   restrict or restart an already running session.
 * - Unknown/null actions (including a sticky-restart redelivery) never start
 *   tracking: there is no persisted session to restore, so silently starting
 *   would lose the paused state and the boot audio restriction.
 */
fun decideTrackingCommand(
    state: TrackingState,
    command: TrackingCommand,
    startTriggerIsBoot: Boolean = false,
): TrackingDecision = when (command) {
    TrackingCommand.START -> when (state) {
        TrackingState.Stopped -> TrackingDecision.START_NEW
        TrackingState.Paused -> TrackingDecision.RESUME
        TrackingState.Running ->
            if (startTriggerIsBoot) TrackingDecision.IGNORE else TrackingDecision.REFRESH
    }
    TrackingCommand.PAUSE -> when (state) {
        TrackingState.Running -> TrackingDecision.PAUSE
        TrackingState.Paused -> TrackingDecision.IGNORE
        TrackingState.Stopped -> TrackingDecision.IGNORE_AND_STOP_SELF
    }
    TrackingCommand.RESUME -> when (state) {
        TrackingState.Paused -> TrackingDecision.RESUME
        TrackingState.Running -> TrackingDecision.IGNORE
        TrackingState.Stopped -> TrackingDecision.IGNORE_AND_STOP_SELF
    }
    TrackingCommand.STOP -> when (state) {
        TrackingState.Running, TrackingState.Paused -> TrackingDecision.STOP
        TrackingState.Stopped -> TrackingDecision.IGNORE_AND_STOP_SELF
    }
    TrackingCommand.REFRESH -> when (state) {
        TrackingState.Running, TrackingState.Paused -> TrackingDecision.REFRESH
        TrackingState.Stopped -> TrackingDecision.IGNORE_AND_STOP_SELF
    }
    TrackingCommand.SPEAK_TEST -> when (state) {
        TrackingState.Running, TrackingState.Paused -> TrackingDecision.SPEAK_TEST
        TrackingState.Stopped -> TrackingDecision.IGNORE_AND_STOP_SELF
    }
    TrackingCommand.DISMISS_MOVEMENT_PROMPT -> when (state) {
        TrackingState.Paused -> TrackingDecision.DISMISS_MOVEMENT_PROMPT
        TrackingState.Running -> TrackingDecision.IGNORE
        TrackingState.Stopped -> TrackingDecision.IGNORE_AND_STOP_SELF
    }
    TrackingCommand.UNKNOWN -> when (state) {
        TrackingState.Running, TrackingState.Paused -> TrackingDecision.IGNORE
        TrackingState.Stopped -> TrackingDecision.IGNORE_AND_STOP_SELF
    }
}

/**
 * Generation gate serializing session transitions against in-flight fix
 * processing.
 *
 * Every transition (start/pause/resume/stop/destroy) and every location
 * stream (re)subscription advances the generation. Fix processing captures a
 * token and may only commit user-visible side effects (notification, banner,
 * TTS, snapshot) through [commitIfCurrent], which checks the token and runs
 * the block under the same lock that [advance] takes. A pause/stop therefore
 * either happens strictly before the commit (commit is dropped) or strictly
 * after it (the side effects were emitted while still Running); there is no
 * check-then-act window.
 *
 * The commit block must be short and non-suspending, and must not advance
 * the generation itself.
 */
class TrackingSessionGate {
    private val lock = Any()
    private var generation: Long = 0L

    fun advance(): Long = synchronized(lock) { ++generation }

    fun current(): Long = synchronized(lock) { generation }

    fun isCurrent(token: Long): Boolean = synchronized(lock) { token == generation }

    /** Runs [block] iff [token] is still the current generation. Returns null when stale. */
    fun <T> commitIfCurrent(token: Long, block: () -> T): T? = synchronized(lock) {
        if (token != generation) null else block()
    }
}

/** Bounded exponential backoff for re-subscribing a failed location stream. */
object LocationRetryPolicy {
    const val INITIAL_DELAY_MS = 1_000L
    const val MAX_DELAY_MS = 30_000L

    fun delayMs(attempt: Int): Long {
        val shift = attempt.coerceIn(0, 5)
        return (INITIAL_DELAY_MS shl shift).coerceAtMost(MAX_DELAY_MS)
    }
}
