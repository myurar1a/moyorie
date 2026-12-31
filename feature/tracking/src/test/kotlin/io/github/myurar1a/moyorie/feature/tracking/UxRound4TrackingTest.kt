package io.github.myurar1a.moyorie.feature.tracking

import io.github.myurar1a.moyorie.core.model.AppSettings
import io.github.myurar1a.moyorie.core.model.ReNotifyMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

class UxRound4TrackingTest {

    @Test
    fun reminderDelayInSecondsIncluding320() {
        assertEquals(
            320,
            ReNotifyPolicy.nextDelaySeconds(
                ReNotifyMode.FIXED, 320, 180, 480,
            ) { 0 },
        )
        assertNull(
            ReNotifyPolicy.nextDelaySeconds(ReNotifyMode.OFF, 320, 180, 480) { 0 },
        )
        // Random draw stays inside the seconds range.
        repeat(50) {
            val drawn = ReNotifyPolicy.nextDelaySeconds(
                ReNotifyMode.RANDOM, 300, 320, 600,
                drawBounded = { bound -> Random(it).nextInt(bound) },
            )!!
            assertTrue(drawn in 320..600)
        }
        // 1-second floor for custom values.
        assertEquals(1, ReNotifyPolicy.resolveFixedSeconds(0))
        assertEquals(7200, ReNotifyPolicy.resolveFixedSeconds(99999))
    }

    @Test
    fun reminderFiresWhilePausedOnlyWhenOptedIn() {
        assertTrue(
            ReNotifyPolicy.shouldFire(
                mode = ReNotifyMode.FIXED,
                isRunning = false,
                pendingStationId = "a",
                currentNearestStationId = "a",
                pendingGeneration = 3,
                currentGeneration = 3,
                isPaused = true,
                continueDuringPause = true,
            ),
        )
        assertFalse(
            ReNotifyPolicy.shouldFire(
                mode = ReNotifyMode.FIXED,
                isRunning = false,
                pendingStationId = "a",
                currentNearestStationId = "a",
                pendingGeneration = 3,
                currentGeneration = 3,
                isPaused = true,
                continueDuringPause = false,
            ),
        )
    }

    @Test
    fun survivedPauseTimerKeepsRemainingTimeOnResume() {
        // Same station, generation advanced by pause/resume: KEEP.
        assertEquals(
            ReNotifyArmAction.KEEP,
            ReNotifyPolicy.decideOnFix(
                mode = ReNotifyMode.FIXED,
                stationChanged = false,
                newStationId = "a",
                pendingStationId = "a",
                pendingGeneration = 3,
                currentGeneration = 5,
                pendingSurvivedPause = true,
            ),
        )
        // Station changed across the pause: discard + fresh arm.
        assertEquals(
            ReNotifyArmAction.ARM,
            ReNotifyPolicy.decideOnFix(
                mode = ReNotifyMode.FIXED,
                stationChanged = true,
                newStationId = "b",
                pendingStationId = "a",
                pendingGeneration = 3,
                currentGeneration = 5,
                pendingSurvivedPause = true,
            ),
        )
    }

    @Test
    fun movementThresholdSubtractsAccuracyRadii() {
        // 150m raw - 30m - 30m accuracy = 90m effective < 100m: no.
        val no = PauseMovementPolicy.evaluate(
            rawDistanceMeters = 150.0,
            baselineAccuracyMeters = 30f,
            fixAccuracyMeters = 30f,
            thresholdMeters = 100,
            baselineStationId = "a",
            currentStationId = "a",
            previousCandidateStationId = null,
            previousConsecutiveCount = 0,
        )
        assertFalse(no.detected)
        assertEquals(90.0, no.effectiveDistanceMeters, 0.001)
        // 200m raw -> 140m effective > 100m: yes.
        val yes = PauseMovementPolicy.evaluate(
            rawDistanceMeters = 200.0,
            baselineAccuracyMeters = 30f,
            fixAccuracyMeters = 30f,
            thresholdMeters = 100,
            baselineStationId = "a",
            currentStationId = "a",
            previousCandidateStationId = null,
            previousConsecutiveCount = 0,
        )
        assertTrue(yes.detected)
    }

    @Test
    fun stationChangeNeedsMoveOrTwoConsecutiveChecks() {
        fun eval(
            raw: Double,
            prevCandidate: String?,
            prevCount: Int,
        ) = PauseMovementPolicy.evaluate(
            rawDistanceMeters = raw,
            baselineAccuracyMeters = 0f,
            fixAccuracyMeters = 0f,
            thresholdMeters = 100,
            baselineStationId = "a",
            currentStationId = "b",
            previousCandidateStationId = prevCandidate,
            previousConsecutiveCount = prevCount,
        )
        // Boundary flap: 20m move, first sighting -> not yet.
        val first = eval(20.0, null, 0)
        assertFalse(first.detected)
        assertEquals(1, first.consecutiveStationChangeCount)
        // Second consecutive sighting of the same station -> detected.
        val second = eval(20.0, first.candidateStationId, first.consecutiveStationChangeCount)
        assertTrue(second.detected)
        // >50m move with station change -> immediate.
        assertTrue(eval(60.0, null, 0).detected)
        // Different candidate resets the streak.
        val reset = PauseMovementPolicy.evaluate(
            rawDistanceMeters = 20.0,
            baselineAccuracyMeters = 0f,
            fixAccuracyMeters = 0f,
            thresholdMeters = 100,
            baselineStationId = "a",
            currentStationId = "c",
            previousCandidateStationId = "b",
            previousConsecutiveCount = 1,
        )
        assertFalse(reset.detected)
        assertEquals(1, reset.consecutiveStationChangeCount)
    }

    @Test
    fun movementCheckIntervalSyncsWithReminder() {
        val synced = AppSettings(
            reNotifyFixedSeconds = 320,
            pauseMovementCheckSyncWithReminder = true,
            pauseMovementCheckIntervalSeconds = 60,
        )
        assertEquals(320, PauseMovementPolicy.checkIntervalSeconds(synced))
        val individual = synced.copy(pauseMovementCheckSyncWithReminder = false)
        assertEquals(60, PauseMovementPolicy.checkIntervalSeconds(individual))
        val random = AppSettings(
            reNotifyMode = ReNotifyMode.RANDOM,
            reNotifyRandomMinSeconds = 180,
            reNotifyRandomMaxSeconds = 480,
        )
        assertEquals(330, PauseMovementPolicy.checkIntervalSeconds(random))
    }
}
