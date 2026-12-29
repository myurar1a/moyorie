package io.github.myurar1a.moyorie.feature.tracking

import io.github.myurar1a.moyorie.core.model.TrackingState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Pure-logic regression tests for the FGS state machine, the generation gate
 * that keeps in-flight fixes from committing after pause/stop, the location
 * retry backoff, and per-station target notification identity.
 */
class TrackingSessionGateTest {

    @Test
    fun onlyStartFromStoppedCreatesSession() {
        assertEquals(
            TrackingDecision.START_NEW,
            decideTrackingCommand(TrackingState.Stopped, TrackingCommand.START),
        )
        // Every other command delivered to a stopped service cleans up the
        // instance instead of leaving a ghost / starting tracking.
        for (command in listOf(
            TrackingCommand.PAUSE,
            TrackingCommand.RESUME,
            TrackingCommand.STOP,
            TrackingCommand.REFRESH,
            TrackingCommand.SPEAK_TEST,
            TrackingCommand.UNKNOWN,
        )) {
            assertEquals(
                "$command from Stopped",
                TrackingDecision.IGNORE_AND_STOP_SELF,
                decideTrackingCommand(TrackingState.Stopped, command),
            )
        }
    }

    @Test
    fun duplicateStartResumesPausedAndRefreshesRunning() {
        assertEquals(
            TrackingDecision.RESUME,
            decideTrackingCommand(TrackingState.Paused, TrackingCommand.START),
        )
        assertEquals(
            TrackingDecision.REFRESH,
            decideTrackingCommand(TrackingState.Running, TrackingCommand.START),
        )
        // A boot-triggered START must never restart/restrict a running session.
        assertEquals(
            TrackingDecision.IGNORE,
            decideTrackingCommand(
                TrackingState.Running,
                TrackingCommand.START,
                startTriggerIsBoot = true,
            ),
        )
    }

    @Test
    fun pauseResumeStopTransitions() {
        assertEquals(
            TrackingDecision.PAUSE,
            decideTrackingCommand(TrackingState.Running, TrackingCommand.PAUSE),
        )
        assertEquals(
            TrackingDecision.IGNORE,
            decideTrackingCommand(TrackingState.Paused, TrackingCommand.PAUSE),
        )
        assertEquals(
            TrackingDecision.RESUME,
            decideTrackingCommand(TrackingState.Paused, TrackingCommand.RESUME),
        )
        assertEquals(
            TrackingDecision.IGNORE,
            decideTrackingCommand(TrackingState.Running, TrackingCommand.RESUME),
        )
        assertEquals(
            TrackingDecision.STOP,
            decideTrackingCommand(TrackingState.Running, TrackingCommand.STOP),
        )
        assertEquals(
            TrackingDecision.STOP,
            decideTrackingCommand(TrackingState.Paused, TrackingCommand.STOP),
        )
        assertEquals(
            TrackingDecision.SPEAK_TEST,
            decideTrackingCommand(TrackingState.Paused, TrackingCommand.SPEAK_TEST),
        )
        // Unknown/null (sticky redelivery) never restarts a live session.
        assertEquals(
            TrackingDecision.IGNORE,
            decideTrackingCommand(TrackingState.Running, TrackingCommand.UNKNOWN),
        )
        assertEquals(
            TrackingDecision.IGNORE,
            decideTrackingCommand(TrackingState.Paused, TrackingCommand.UNKNOWN),
        )
    }

    @Test
    fun generationGateDropsStaleCommits() {
        val gate = TrackingSessionGate()
        val token = gate.advance()
        assertTrue(gate.isCurrent(token))
        assertEquals("committed", gate.commitIfCurrent(token) { "committed" })

        // Pause/stop advances the generation: the in-flight fix token is stale.
        gate.advance()
        assertFalse(gate.isCurrent(token))
        var sideEffectRan = false
        assertNull(gate.commitIfCurrent(token) { sideEffectRan = true })
        assertFalse(sideEffectRan)

        val nextToken = gate.current()
        assertEquals(42, gate.commitIfCurrent(nextToken) { 42 })
    }

    @Test
    fun locationRetryBackoffIsBoundedExponential() {
        assertEquals(1_000L, LocationRetryPolicy.delayMs(0))
        assertEquals(2_000L, LocationRetryPolicy.delayMs(1))
        assertEquals(4_000L, LocationRetryPolicy.delayMs(2))
        assertEquals(16_000L, LocationRetryPolicy.delayMs(4))
        assertEquals(30_000L, LocationRetryPolicy.delayMs(5))
        assertEquals(30_000L, LocationRetryPolicy.delayMs(100))
        assertEquals(1_000L, LocationRetryPolicy.delayMs(-3))
    }

    @Test
    fun targetNotificationTagIsPerStation() {
        assertEquals("target:123", TrackingNotifications.targetNotificationTag("123"))
        assertTrue(
            TrackingNotifications.targetNotificationTag("1") !=
                TrackingNotifications.targetNotificationTag("2"),
        )
    }
}
