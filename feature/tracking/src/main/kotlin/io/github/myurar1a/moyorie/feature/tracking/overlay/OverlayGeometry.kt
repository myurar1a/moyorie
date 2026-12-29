package io.github.myurar1a.moyorie.feature.tracking.overlay

import io.github.myurar1a.moyorie.core.model.DeviceLocalState
import io.github.myurar1a.moyorie.core.model.HudAnchorEdge
import kotlin.math.roundToInt

data class SafeRect(
    val left: Int,
    val top: Int,
    val right: Int,
    val bottom: Int,
)

data class HudLayoutResult(
    val x: Int,
    val y: Int,
    val anchorEdge: HudAnchorEdge,
    val posXRatio: Float,
    val posYRatio: Float,
)

/**
 * Pure coordinate clamping & edge-snap ratio calculation matching docs/04 §2.3.
 */
object OverlayGeometry {
    fun computeClampedHudPosition(
        safeRect: SafeRect,
        hudWidthPx: Int,
        hudHeightPx: Int,
        state: DeviceLocalState,
    ): HudLayoutResult {
        val movableW = (safeRect.right - safeRect.left - hudWidthPx).coerceAtLeast(0)
        val movableH = (safeRect.bottom - safeRect.top - hudHeightPx).coerceAtLeast(0)

        val clampedXRatio = state.miniHudPosXRatio.coerceIn(0f, 1f)
        val clampedYRatio = state.miniHudPosYRatio.coerceIn(0f, 1f)

        val rawX = if (state.miniHudAnchorEdge == HudAnchorEdge.START) {
            safeRect.left
        } else {
            safeRect.left + (movableW * clampedXRatio).roundToInt()
        }
        val rawY = safeRect.top + (movableH * clampedYRatio).roundToInt()

        val targetX = rawX.coerceIn(safeRect.left, safeRect.left + movableW)
        val targetY = rawY.coerceIn(safeRect.top, safeRect.top + movableH)
        return HudLayoutResult(
            x = targetX,
            y = targetY,
            anchorEdge = state.miniHudAnchorEdge,
            posXRatio = if (movableW == 0) 0f else ((targetX - safeRect.left).toFloat() / movableW).coerceIn(0f, 1f),
            posYRatio = if (movableH == 0) 0f else ((targetY - safeRect.top).toFloat() / movableH).coerceIn(0f, 1f),
        )
    }

    fun snapAndComputeRatio(
        safeRect: SafeRect,
        hudWidthPx: Int,
        hudHeightPx: Int,
        rawX: Int,
        rawY: Int,
    ): HudLayoutResult {
        val movableW = (safeRect.right - safeRect.left - hudWidthPx).coerceAtLeast(0)
        val movableH = (safeRect.bottom - safeRect.top - hudHeightPx).coerceAtLeast(0)

        val clampedX = rawX.coerceIn(safeRect.left, safeRect.left + movableW)
        val clampedY = rawY.coerceIn(safeRect.top, safeRect.top + movableH)
        val centerX = clampedX + hudWidthPx / 2f
        val safeMidX = (safeRect.left + safeRect.right) / 2f
        val anchor = if (centerX < safeMidX) HudAnchorEdge.START else HudAnchorEdge.END
        val snappedX = if (anchor == HudAnchorEdge.START) safeRect.left else safeRect.left + movableW
        val xRatio = if (anchor == HudAnchorEdge.START || movableW == 0) 0f else 1f
        val yRatio = if (movableH == 0) 0f else ((clampedY - safeRect.top).toFloat() / movableH).coerceIn(0f, 1f)

        return HudLayoutResult(
            x = snappedX,
            y = clampedY,
            anchorEdge = anchor,
            posXRatio = xRatio,
            posYRatio = yRatio,
        )
    }
}
