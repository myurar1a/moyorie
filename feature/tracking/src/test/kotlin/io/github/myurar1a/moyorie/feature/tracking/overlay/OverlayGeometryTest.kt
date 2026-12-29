package io.github.myurar1a.moyorie.feature.tracking.overlay

import io.github.myurar1a.moyorie.core.model.DeviceLocalState
import io.github.myurar1a.moyorie.core.model.HudAnchorEdge
import org.junit.Assert.assertEquals
import org.junit.Test

class OverlayGeometryTest {
    @Test
    fun clampsHudWithinSafeRectAndHandlesZeroMovableSpace() {
        val safe = SafeRect(left = 40, top = 100, right = 1040, bottom = 2200)

        val start = OverlayGeometry.computeClampedHudPosition(
            safeRect = safe,
            hudWidthPx = 200,
            hudHeightPx = 100,
            state = DeviceLocalState(
                miniHudAnchorEdge = HudAnchorEdge.START,
                miniHudPosXRatio = 0.9f,
                miniHudPosYRatio = 0.5f,
            ),
        )
        assertEquals(40, start.x)
        assertEquals(1100, start.y)

        val end = OverlayGeometry.computeClampedHudPosition(
            safeRect = safe,
            hudWidthPx = 200,
            hudHeightPx = 100,
            state = DeviceLocalState(
                miniHudAnchorEdge = HudAnchorEdge.END,
                miniHudPosXRatio = 1.0f,
                miniHudPosYRatio = 2.0f, // out of bounds -> clamped to 1.0
            ),
        )
        assertEquals(840, end.x)
        assertEquals(2100, end.y)
        assertEquals(1.0f, end.posYRatio, 0.001f)

        // When HUD is larger than safe rect, movable == 0 -> ratio == 0f
        val tiny = SafeRect(0, 0, 100, 100)
        val clamped = OverlayGeometry.computeClampedHudPosition(tiny, 300, 300, DeviceLocalState())
        assertEquals(0, clamped.x)
        assertEquals(0, clamped.y)
        assertEquals(0f, clamped.posXRatio, 0.001f)
        assertEquals(0f, clamped.posYRatio, 0.001f)
    }

    @Test
    fun snapAndComputeRatioSnapsToNearestEdge() {
        val safe = SafeRect(0, 100, 1000, 2100)
        val left = OverlayGeometry.snapAndComputeRatio(safe, 200, 100, rawX = 120, rawY = 600)
        assertEquals(HudAnchorEdge.START, left.anchorEdge)
        assertEquals(0, left.x)
        assertEquals(0f, left.posXRatio, 0.001f)

        val right = OverlayGeometry.snapAndComputeRatio(safe, 200, 100, rawX = 650, rawY = 600)
        assertEquals(HudAnchorEdge.END, right.anchorEdge)
        assertEquals(800, right.x)
        assertEquals(1f, right.posXRatio, 0.001f)
    }
}
