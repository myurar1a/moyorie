package io.github.myurar1a.moyorie.feature.home

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class FullscreenAndDrawerLogicTest {

    @Test
    fun manualFullscreenEntersAndExits() {
        var state = FullscreenState.initial(inMultiWindow = false, autoSetting = true)
        assertFalse(state.effective)
        state = state.enterManual()
        assertTrue(state.effective)
        assertFalse(state.isAutoOnly)
        state = state.exitRequested()
        assertFalse(state.effective)
        assertFalse(state.autoSuppressed)
    }

    @Test
    fun multiWindowAutoEntryAndSuppression() {
        var state = FullscreenState.initial(inMultiWindow = false, autoSetting = true)
        state = state.onMultiWindowChanged(true)
        assertTrue(state.effective)
        assertTrue(state.isAutoOnly)
        // Exiting suppresses auto re-entry for this multi-window session.
        state = state.exitRequested()
        assertFalse(state.effective)
        assertTrue(state.autoSuppressed)
        // Leaving and re-entering multi-window resets suppression.
        state = state.onMultiWindowChanged(false)
        assertFalse(state.autoSuppressed)
        state = state.onMultiWindowChanged(true)
        assertTrue(state.effective)
    }

    @Test
    fun autoSettingOffPreventsAutoEntryAndExitIsImmediate() {
        var state = FullscreenState.initial(inMultiWindow = true, autoSetting = false)
        assertFalse(state.effective)
        state = state.onAutoSettingChanged(true)
        assertTrue(state.effective)
        state = state.onAutoSettingChanged(false)
        assertFalse(state.effective)
    }

    @Test
    fun manualSurvivesMultiWindowExitAndTabSwitches() {
        // Fullscreen continues across tabs (round 3): nothing in the
        // state machine clears it on a tab switch.
        var state = FullscreenState.initial(inMultiWindow = true, autoSetting = true)
            .enterManual()
        state = state.onMultiWindowChanged(false)
        assertTrue(state.effective)
    }

    @Test
    fun reconciledEnvironmentChangeResetsSuppression() {
        // Regression: the caller rebuilds the state from a flag snapshot
        // each composition. Feeding the current environment to
        // onMultiWindowChanged() was a no-op, so suppression never reset
        // and re-entering a split did not auto-enter fullscreen.
        val suppressed = FullscreenState(manual = false, autoSuppressed = true)
        val split = FullscreenEnvironment(inMultiWindow = true, autoSetting = true)
        val full = FullscreenEnvironment(inMultiWindow = false, autoSetting = true)

        // Same environment as last composition: suppression kept.
        assertTrue(suppressed.reconciled(split, split).autoSuppressed)
        assertFalse(suppressed.reconciled(split, split).effective)
        // Leaving the split resets it...
        val left = suppressed.reconciled(split, full)
        assertFalse(left.autoSuppressed)
        assertFalse(left.effective)
        // ...so re-entering auto-enters again.
        val reentered = FullscreenState(
            manual = left.manual,
            autoSuppressed = left.autoSuppressed,
        ).reconciled(full, split)
        assertTrue(reentered.effective)
        assertTrue(reentered.isAutoOnly)
        // First composition (no previous environment) keeps the flags.
        assertTrue(suppressed.reconciled(null, split).autoSuppressed)
        // Toggling the auto setting also resets suppression.
        val autoOff = FullscreenEnvironment(inMultiWindow = true, autoSetting = false)
        assertFalse(suppressed.reconciled(split, autoOff).autoSuppressed)
        // Manual fullscreen is preserved across reconciliation.
        val manual = FullscreenState(manual = true, autoSuppressed = true)
        assertTrue(manual.reconciled(split, full).manual)
        assertTrue(manual.reconciled(split, full).effective)
    }

    @Test
    fun exitInMultiWindowWithManualAlsoSuppressesAuto() {
        var state = FullscreenState.initial(inMultiWindow = true, autoSetting = true)
            .enterManual()
        state = state.exitRequested()
        assertFalse(state.effective)
        assertTrue(state.autoSuppressed)
    }

    @Test
    fun zoomClampsToSupportedRange() {
        assertEquals(13.0, HomeMapLogic.zoomAfter(12.0, 1.0), 0.0)
        assertEquals(19.0, HomeMapLogic.zoomAfter(18.6, 1.0), 0.0)
        assertEquals(19.0, HomeMapLogic.zoomAfter(19.0, 1.0), 0.0)
        assertEquals(3.0, HomeMapLogic.zoomAfter(3.4, -1.0), 0.0)
        assertEquals(3.0, HomeMapLogic.zoomAfter(3.0, -1.0), 0.0)
    }

    @Test
    fun drawerAnchorsFollowPeekHalfExpanded() {
        val anchors = HomeMapLogic.drawerAnchorOffsetsPx(
            containerHeightPx = 1000f,
            peekHeightPx = 92f,
        )
        assertEquals(0f, anchors[BottomSheetStage.EXPANDED])
        assertEquals(720f - 420f, anchors[BottomSheetStage.HALF])
        assertEquals(720f - 92f, anchors[BottomSheetStage.COLLAPSED])
    }

    @Test
    fun drawerSnapUsesPositionThreshold() {
        val anchors = HomeMapLogic.drawerAnchorOffsetsPx(1000f, 92f)
        val collapsed = anchors.getValue(BottomSheetStage.COLLAPSED)
        val half = anchors.getValue(BottomSheetStage.HALF)
        // Small drag up from collapsed stays collapsed.
        assertEquals(
            BottomSheetStage.COLLAPSED,
            HomeMapLogic.drawerSnapTarget(
                BottomSheetStage.COLLAPSED, collapsed - 40f, 0f, anchors, density = 1f,
            ),
        )
        // Drag past 35% of the collapsed->half distance snaps to half.
        val distance = collapsed - half
        assertEquals(
            BottomSheetStage.HALF,
            HomeMapLogic.drawerSnapTarget(
                BottomSheetStage.COLLAPSED, collapsed - distance * 0.4f, 0f, anchors, density = 1f,
            ),
        )
        // Dragging down from half past the threshold collapses.
        assertEquals(
            BottomSheetStage.COLLAPSED,
            HomeMapLogic.drawerSnapTarget(
                BottomSheetStage.HALF, half + distance * 0.4f, 0f, anchors, density = 1f,
            ),
        )
    }

    @Test
    fun drawerSnapUsesVelocityThreshold() {
        val anchors = HomeMapLogic.drawerAnchorOffsetsPx(1000f, 92f)
        val collapsed = anchors.getValue(BottomSheetStage.COLLAPSED)
        // Fast upward fling from collapsed goes to half even with tiny travel.
        assertEquals(
            BottomSheetStage.HALF,
            HomeMapLogic.drawerSnapTarget(
                BottomSheetStage.COLLAPSED, collapsed - 5f, -200f, anchors, density = 1f,
            ),
        )
        // Fast downward fling from expanded goes to half.
        assertEquals(
            BottomSheetStage.HALF,
            HomeMapLogic.drawerSnapTarget(
                BottomSheetStage.EXPANDED, 5f, 200f, anchors, density = 1f,
            ),
        )
        // Slow release at an anchor stays.
        assertEquals(
            BottomSheetStage.HALF,
            HomeMapLogic.drawerSnapTarget(
                BottomSheetStage.HALF,
                anchors.getValue(BottomSheetStage.HALF),
                0f,
                anchors,
                density = 1f,
            ),
        )
    }

    @Test
    fun drawerHeaderTapCyclesStages() {
        assertEquals(BottomSheetStage.HALF, HomeMapLogic.nextDrawerStage(BottomSheetStage.COLLAPSED))
        assertEquals(BottomSheetStage.EXPANDED, HomeMapLogic.nextDrawerStage(BottomSheetStage.HALF))
        assertEquals(BottomSheetStage.COLLAPSED, HomeMapLogic.nextDrawerStage(BottomSheetStage.EXPANDED))
    }

    @Test
    fun oneShotStaleFallbackOnlyWithinFiveMinutes() {
        val now = 1_000_000L
        assertEquals(0, HomeMapLogic.oneShotStaleAgeMinutes(now - 30_000L, now))
        assertEquals(3, HomeMapLogic.oneShotStaleAgeMinutes(now - 3 * 60_000L, now))
        assertEquals(5, HomeMapLogic.oneShotStaleAgeMinutes(now - 5 * 60_000L, now))
        assertNull(HomeMapLogic.oneShotStaleAgeMinutes(now - 5 * 60_000L - 1L, now))
        assertNull(HomeMapLogic.oneShotStaleAgeMinutes(now + 1_000L, now))
    }
}
