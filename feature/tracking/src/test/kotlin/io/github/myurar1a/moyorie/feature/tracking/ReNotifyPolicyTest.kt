package io.github.myurar1a.moyorie.feature.tracking

import io.github.myurar1a.moyorie.core.model.AppSettings
import io.github.myurar1a.moyorie.core.model.ReNotifyMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

class ReNotifyPolicyTest {

    @Test
    fun fixedIntervalIsClampedToSupportedRange() {
        assertEquals(5, ReNotifyPolicy.resolveFixedMinutes(5))
        assertEquals(1, ReNotifyPolicy.resolveFixedMinutes(1))
        assertEquals(120, ReNotifyPolicy.resolveFixedMinutes(120))
        // Restored out-of-range values are clamped at the use site.
        assertEquals(1, ReNotifyPolicy.resolveFixedMinutes(0))
        assertEquals(1, ReNotifyPolicy.resolveFixedMinutes(-30))
        assertEquals(120, ReNotifyPolicy.resolveFixedMinutes(999))
    }

    @Test
    fun randomRangeValidationAndClamping() {
        assertTrue(ReNotifyPolicy.isValidRandomRange(3, 8))
        assertTrue(ReNotifyPolicy.isValidRandomRange(1, 120))
        assertFalse(ReNotifyPolicy.isValidRandomRange(0, 8))
        assertFalse(ReNotifyPolicy.isValidRandomRange(8, 8))
        assertFalse(ReNotifyPolicy.isValidRandomRange(8, 3))
        assertFalse(ReNotifyPolicy.isValidRandomRange(3, 121))

        assertEquals(3..8, ReNotifyPolicy.resolveRandomRange(3, 8))
        assertEquals(1..2, ReNotifyPolicy.resolveRandomRange(0, 0))
        assertEquals(8..9, ReNotifyPolicy.resolveRandomRange(8, 3))
        assertEquals(119..120, ReNotifyPolicy.resolveRandomRange(200, 300))
        assertEquals(1..2, ReNotifyPolicy.resolveRandomRange(-5, -1))
    }

    @Test
    fun offModeNeverArmsAndFixedModeUsesClampedInterval() {
        assertNull(
            ReNotifyPolicy.nextDelayMinutes(ReNotifyMode.OFF, 5, 3, 8) { 0 },
        )
        assertEquals(
            5,
            ReNotifyPolicy.nextDelayMinutes(ReNotifyMode.FIXED, 5, 3, 8) {
                throw AssertionError("fixed mode must not draw")
            },
        )
        assertEquals(
            120,
            ReNotifyPolicy.nextDelayMinutes(ReNotifyMode.FIXED, 999, 3, 8) { 0 },
        )
    }

    @Test
    fun randomModeDrawsWithinRangeAndRedrawsEveryArm() {
        // Injected draw source: lower bound, upper bound, then mid-range.
        val draws = ArrayDeque(listOf(0, 5, 2))
        val bounds = mutableListOf<Int>()
        val delays = List(3) {
            ReNotifyPolicy.nextDelayMinutes(ReNotifyMode.RANDOM, 5, 3, 8) { bound ->
                bounds += bound
                draws.removeFirst()
            }
        }
        assertEquals(listOf(3, 8, 5), delays)
        // Inclusive 3..8 span is drawn fresh on every arm.
        assertEquals(listOf(6, 6, 6), bounds)

        // A misbehaving draw source cannot escape the range.
        assertEquals(
            8,
            ReNotifyPolicy.nextDelayMinutes(ReNotifyMode.RANDOM, 5, 3, 8) { 999 },
        )
        assertEquals(
            3,
            ReNotifyPolicy.nextDelayMinutes(ReNotifyMode.RANDOM, 5, 3, 8) { -1 },
        )
    }

    @Test
    fun randomModeWithSeededRandomStaysInRangeAndVaries() {
        val settings = AppSettings(
            reNotifyMode = ReNotifyMode.RANDOM,
            reNotifyRandomMinMinutes = 3,
            reNotifyRandomMaxMinutes = 8,
        )
        val first = List(50) { ReNotifyPolicy.nextDelayMinutes(settings, Random(42)) }
        // Same seed replays the same first draw; bounds always hold.
        assertTrue(first.all { it == first.first() })
        val sequenceRandom = Random(42)
        val sequence = List(50) { ReNotifyPolicy.nextDelayMinutes(settings, sequenceRandom)!! }
        assertTrue(sequence.all { it in 3..8 })
        assertTrue("repeats must re-draw, not reuse one interval", sequence.toSet().size > 1)
    }

    @Test
    fun decideOnFixArmsKeepsAndCancels() {
        // Station change re-arms even if a timer for the old station pends
        // (including when the change notification was cooldown-suppressed).
        assertEquals(
            ReNotifyArmAction.ARM,
            ReNotifyPolicy.decideOnFix(
                mode = ReNotifyMode.FIXED,
                stationChanged = true,
                newStationId = "B",
                pendingStationId = "A",
                pendingGeneration = 7L,
                currentGeneration = 7L,
            ),
        )
        // Same station, live pending timer: continued fixes never reset it.
        assertEquals(
            ReNotifyArmAction.KEEP,
            ReNotifyPolicy.decideOnFix(
                mode = ReNotifyMode.RANDOM,
                stationChanged = false,
                newStationId = "A",
                pendingStationId = "A",
                pendingGeneration = 7L,
                currentGeneration = 7L,
            ),
        )
        // Same station, no pending timer: first fix after Resume (Pause
        // discarded it) or after switching the mode ON mid-stay.
        assertEquals(
            ReNotifyArmAction.ARM,
            ReNotifyPolicy.decideOnFix(
                mode = ReNotifyMode.FIXED,
                stationChanged = false,
                newStationId = "A",
                pendingStationId = null,
                pendingGeneration = null,
                currentGeneration = 8L,
            ),
        )
        // Pending timer orphaned by a generation advance (stream
        // resubscription) re-arms instead of being kept forever.
        assertEquals(
            ReNotifyArmAction.ARM,
            ReNotifyPolicy.decideOnFix(
                mode = ReNotifyMode.FIXED,
                stationChanged = false,
                newStationId = "A",
                pendingStationId = "A",
                pendingGeneration = 7L,
                currentGeneration = 8L,
            ),
        )
        // Pending timer for another station without a change flag: re-arm.
        assertEquals(
            ReNotifyArmAction.ARM,
            ReNotifyPolicy.decideOnFix(
                mode = ReNotifyMode.FIXED,
                stationChanged = false,
                newStationId = "B",
                pendingStationId = "A",
                pendingGeneration = 7L,
                currentGeneration = 7L,
            ),
        )
        // OFF cancels regardless of station movement.
        assertEquals(
            ReNotifyArmAction.CANCEL,
            ReNotifyPolicy.decideOnFix(
                mode = ReNotifyMode.OFF,
                stationChanged = true,
                newStationId = "B",
                pendingStationId = "A",
                pendingGeneration = 7L,
                currentGeneration = 7L,
            ),
        )
        assertEquals(
            ReNotifyArmAction.CANCEL,
            ReNotifyPolicy.decideOnFix(
                mode = ReNotifyMode.OFF,
                stationChanged = false,
                newStationId = "A",
                pendingStationId = null,
                pendingGeneration = null,
                currentGeneration = 7L,
            ),
        )
    }

    @Test
    fun shouldFireRevalidatesStateGenerationAndStation() {
        fun fire(
            mode: ReNotifyMode = ReNotifyMode.FIXED,
            isRunning: Boolean = true,
            pendingStationId: String = "A",
            currentNearestStationId: String? = "A",
            pendingGeneration: Long = 7L,
            currentGeneration: Long = 7L,
        ): Boolean = ReNotifyPolicy.shouldFire(
            mode = mode,
            isRunning = isRunning,
            pendingStationId = pendingStationId,
            currentNearestStationId = currentNearestStationId,
            pendingGeneration = pendingGeneration,
            currentGeneration = currentGeneration,
        )

        assertTrue(fire())
        // FIXED<->RANDOM switch does not stop a pending timer.
        assertTrue(fire(mode = ReNotifyMode.RANDOM))
        assertFalse(fire(mode = ReNotifyMode.OFF))
        assertFalse(fire(isRunning = false))
        assertFalse(fire(currentNearestStationId = "B"))
        assertFalse(fire(currentNearestStationId = null))
        assertFalse(fire(currentGeneration = 8L))
    }

    @Test
    fun elapsedMinutesIsAtLeastOne() {
        assertEquals(5L, ReNotifyPolicy.elapsedMinutes(0L + 60_000L, 60_000L + 5 * 60_000L))
        assertEquals(1L, ReNotifyPolicy.elapsedMinutes(60_000L, 61_000L))
        assertEquals(1L, ReNotifyPolicy.elapsedMinutes(0L, 999_999_999L))
        assertEquals(1L, ReNotifyPolicy.elapsedMinutes(120_000L, 60_000L))
    }
}
