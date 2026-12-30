package io.github.myurar1a.moyorie.feature.home

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MapControlLayoutLogicTest {

    private fun decide(
        containerWidthDp: Float = 400f,
        containerHeightDp: Float = 800f,
        inMultiWindow: Boolean = false,
        topClusterTopDp: Float = 84f,
        topButtonCount: Int = 2,
        bottomButtonCount: Int = 4,
        drawerVisibleHeightDp: Float = 92f,
        drawerExpandedHeightDp: Float = 576f,
        topObstructionBottomDp: Float = 76f,
    ): MapControlLayoutDecision = MapControlLayoutLogic.decide(
        containerWidthDp = containerWidthDp,
        containerHeightDp = containerHeightDp,
        inMultiWindow = inMultiWindow,
        topClusterTopDp = topClusterTopDp,
        topClusterHeightDp = MapControlLayoutLogic.clusterHeightDp(topButtonCount),
        bottomClusterHeightDp = MapControlLayoutLogic.clusterHeightDp(bottomButtonCount),
        bottomClusterBottomMarginDp = 20f,
        drawerVisibleHeightDp = drawerVisibleHeightDp,
        drawerExpandedHeightDp = drawerExpandedHeightDp,
        topObstructionBottomDp = topObstructionBottomDp,
    )

    @Test
    fun clusterHeightCountsButtonsAndSpacing() {
        assertEquals(0f, MapControlLayoutLogic.clusterHeightDp(0), 0f)
        assertEquals(48f, MapControlLayoutLogic.clusterHeightDp(1), 0f)
        assertEquals(4 * 48f + 3 * 8f, MapControlLayoutLogic.clusterHeightDp(4), 0f)
    }

    @Test
    fun normalPortraitKeepsTopEndAndBottom() {
        val decision = decide()
        assertFalse(decision.topClusterAtStart)
        assertTrue(decision.showBottomCluster)
    }

    @Test
    fun multiWindowAlwaysMovesTopClusterToStart() {
        // Same roomy geometry as the normal case: only multi-window differs.
        val decision = decide(inMultiWindow = true)
        assertTrue(decision.topClusterAtStart)
        assertTrue(decision.showBottomCluster)
    }

    @Test
    fun shortWindowCollisionMovesTopClusterToStartWithoutMultiWindow() {
        val decision = decide(
            containerHeightDp = 350f,
            topClusterTopDp = 12f,
            drawerVisibleHeightDp = 0f,
            drawerExpandedHeightDp = 0f,
            topObstructionBottomDp = 4f,
        )
        assertTrue(decision.topClusterAtStart)
        assertTrue(decision.showBottomCluster)
    }

    @Test
    fun halfDrawerCollisionMovesTopClusterButKeepsBottom() {
        // Drawer at HALF (42% of 800) lifts the bottom cluster into the
        // tall top cluster; moving the top cluster resolves it.
        val decision = decide(
            topButtonCount = 4,
            drawerVisibleHeightDp = 336f,
        )
        assertTrue(decision.topClusterAtStart)
        assertTrue(decision.showBottomCluster)
    }

    @Test
    fun halfDrawerStillOverlappingTopObstructionHidesBottomLast() {
        // Short window: even after moving the top cluster, the bottom
        // cluster reaches into the full-width status card.
        val decision = decide(
            containerHeightDp = 520f,
            drawerVisibleHeightDp = 218f,
            drawerExpandedHeightDp = 374f,
        )
        assertTrue(decision.topClusterAtStart)
        assertFalse(decision.showBottomCluster)
    }

    @Test
    fun expandedDrawerHidesBottomCluster() {
        val decision = decide(drawerVisibleHeightDp = 576f)
        assertFalse(decision.showBottomCluster)
    }

    @Test
    fun expandedDrawerInMultiWindowMovesTopAndHidesBottom() {
        val decision = decide(inMultiWindow = true, drawerVisibleHeightDp = 576f)
        assertTrue(decision.topClusterAtStart)
        assertFalse(decision.showBottomCluster)
    }

    @Test
    fun justBelowExpandedKeepsBottomWhenGeometryAllows() {
        // Current height, not settled stage: 700 of 720 expanded is not
        // expanded-equivalent, and the bottom cluster clears the card.
        val decision = decide(
            containerHeightDp = 1_000f,
            bottomButtonCount = 2,
            drawerVisibleHeightDp = 700f,
            drawerExpandedHeightDp = 720f,
        )
        assertTrue(decision.topClusterAtStart)
        assertTrue(decision.showBottomCluster)
    }

    @Test
    fun narrowWindowWhereMovedTopStillOverlapsBottomHidesBottom() {
        val narrow = decide(
            containerWidthDp = 120f,
            containerHeightDp = 350f,
            topClusterTopDp = 12f,
            drawerVisibleHeightDp = 0f,
            drawerExpandedHeightDp = 0f,
            topObstructionBottomDp = 4f,
        )
        assertTrue(narrow.topClusterAtStart)
        assertFalse(narrow.showBottomCluster)

        val wider = decide(
            containerWidthDp = 200f,
            containerHeightDp = 350f,
            topClusterTopDp = 12f,
            drawerVisibleHeightDp = 0f,
            drawerExpandedHeightDp = 0f,
            topObstructionBottomDp = 4f,
        )
        assertTrue(wider.topClusterAtStart)
        assertTrue(wider.showBottomCluster)
    }

    // --- Fullscreen staged shrink/hide (round 3) ---

    private fun staged(
        available42: Float,
        available36: Float = available42,
        zoom: Boolean = true,
        hasFullscreen: Boolean = true,
        isExit: Boolean = true,
    ) = FullscreenButtonLayoutLogic.decide(
        availableHeightAt42Dp = available42,
        availableHeightAt36Dp = available36,
        zoomButtonsVisible = zoom,
        hasFullscreenButton = hasFullscreen,
        fullscreenButtonIsExit = isExit,
    )

    @Test
    fun fullscreenButtonsStartAt42ThenShrinkTo36() {
        // 4 buttons: 42dp -> 4*42+3*8 = 192; 36dp -> 168.
        val roomy = staged(available42 = 192f)
        assertEquals(42f, roomy.buttonSizeDp, 0f)
        assertTrue(roomy.showFullscreenButton && roomy.showZoomButtons)
        assertTrue(roomy.showMyLocationButton)
        assertFalse(roomy.exitPromotedToMenuTop)

        val tight = staged(available42 = 191f, available36 = 168f)
        assertEquals(36f, tight.buttonSizeDp, 0f)
        assertTrue(tight.showFullscreenButton && tight.showZoomButtons)
        assertTrue(tight.showMyLocationButton)
    }

    @Test
    fun fullscreenButtonsHideInOrderFullscreenZoomMyLocation() {
        // Hide fullscreen first (3 buttons at 36dp = 132), exit promoted.
        val noFullscreen = staged(available42 = 100f, available36 = 132f)
        assertFalse(noFullscreen.showFullscreenButton)
        assertTrue(noFullscreen.showZoomButtons)
        assertTrue(noFullscreen.showMyLocationButton)
        assertTrue(noFullscreen.exitPromotedToMenuTop)

        // Then zoom (my-location alone = 36).
        val noZoom = staged(available42 = 100f, available36 = 36f)
        assertFalse(noZoom.showFullscreenButton)
        assertFalse(noZoom.showZoomButtons)
        assertTrue(noZoom.showMyLocationButton)
        assertTrue(noZoom.exitPromotedToMenuTop)

        // Then my-location too; the menu button (not decided here) stays.
        val none = staged(available42 = 100f, available36 = 35f)
        assertFalse(none.showFullscreenButton)
        assertFalse(none.showZoomButtons)
        assertFalse(none.showMyLocationButton)
        assertTrue(none.exitPromotedToMenuTop)
    }

    @Test
    fun autoFullscreenHasNoBottomExitToPromote() {
        val decision = staged(
            available42 = 100f,
            available36 = 100f,
            hasFullscreen = false,
            isExit = false,
        )
        assertFalse(decision.showFullscreenButton)
        assertFalse(decision.exitPromotedToMenuTop)
        // Zoom + my-location at 36dp = 3*36+2*8 = 124 > 100, so zoom hides.
        assertFalse(decision.showZoomButtons)
        assertTrue(decision.showMyLocationButton)
    }

    @Test
    fun zoomButtonsOffFreesSpace() {
        // My-location + fullscreen at 42dp = 92.
        val decision = staged(available42 = 92f, zoom = false)
        assertEquals(42f, decision.buttonSizeDp, 0f)
        assertFalse(decision.showZoomButtons)
        assertTrue(decision.showFullscreenButton)
        assertTrue(decision.showMyLocationButton)
    }
}
