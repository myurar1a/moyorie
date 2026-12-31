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
        bottomClusterHeightWithoutFullscreenDp =
            MapControlLayoutLogic.clusterHeightDp(bottomButtonCount - 1),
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
    fun normalPortraitKeepsBottomAndFullscreenShortcut() {
        val decision = decide()
        assertFalse(decision.topClusterAtStart)
        assertTrue(decision.showBottomCluster)
        assertTrue(decision.showFullscreenButton)
    }

    @Test
    fun multiWindowDoesNotMoveAnythingMenuIsFixedTopStart() {
        // UX round 4: menu always top-start, layers/compass top-end,
        // in split view too; geometry alone decides the bottom cluster.
        val decision = decide(inMultiWindow = true)
        assertFalse(decision.topClusterAtStart)
        assertTrue(decision.showBottomCluster)
        assertTrue(decision.showFullscreenButton)
    }

    @Test
    fun shortWindowDropsOnlyFullscreenShortcut() {
        // Actual-size judgement: the full cluster would overlap the
        // top-end cluster, but without the fullscreen shortcut it fits,
        // so only that button drops (menu tile remains the route).
        val decision = decide(
            containerHeightDp = 350f,
            topClusterTopDp = 12f,
            drawerVisibleHeightDp = 0f,
            drawerExpandedHeightDp = 0f,
            topObstructionBottomDp = 4f,
        )
        assertTrue(decision.showBottomCluster)
        assertFalse(decision.showFullscreenButton)
    }

    @Test
    fun halfDrawerKeepsBottomWhenItActuallyFits() {
        val decision = decide(drawerVisibleHeightDp = 336f)
        assertTrue(decision.showBottomCluster)
        assertTrue(decision.showFullscreenButton)
    }

    @Test
    fun halfDrawerOverlappingTopBarHidesBottom() {
        val decision = decide(
            containerHeightDp = 520f,
            drawerVisibleHeightDp = 218f,
            drawerExpandedHeightDp = 374f,
        )
        assertFalse(decision.showBottomCluster)
        assertFalse(decision.showFullscreenButton)
    }

    @Test
    fun expandedDrawerHidesBottomCluster() {
        val decision = decide(drawerVisibleHeightDp = 576f)
        assertFalse(decision.showBottomCluster)
    }

    @Test
    fun expandedDrawerInMultiWindowHidesBottom() {
        val decision = decide(inMultiWindow = true, drawerVisibleHeightDp = 576f)
        assertFalse(decision.showBottomCluster)
    }

    @Test
    fun justBelowExpandedDropsShortcutButKeepsBottom() {
        // Current height, not settled stage: 700 of 720 expanded is not
        // expanded-equivalent; the shortcut alone does not fit.
        val decision = decide(
            containerHeightDp = 1_000f,
            bottomButtonCount = 2,
            drawerVisibleHeightDp = 700f,
            drawerExpandedHeightDp = 720f,
        )
        assertTrue(decision.showBottomCluster)
        assertFalse(decision.showFullscreenButton)
    }

    @Test
    fun widthNoLongerAffectsBottomDecision() {
        // Menu (start) and bottom cluster (end) never share an x range
        // decision any more; narrow and wide agree.
        val narrow = decide(
            containerWidthDp = 120f,
            containerHeightDp = 350f,
            topClusterTopDp = 12f,
            drawerVisibleHeightDp = 0f,
            drawerExpandedHeightDp = 0f,
            topObstructionBottomDp = 4f,
        )
        val wider = decide(
            containerWidthDp = 400f,
            containerHeightDp = 350f,
            topClusterTopDp = 12f,
            drawerVisibleHeightDp = 0f,
            drawerExpandedHeightDp = 0f,
            topObstructionBottomDp = 4f,
        )
        assertEquals(wider, narrow)
        assertTrue(narrow.showBottomCluster)
        assertFalse(narrow.showFullscreenButton)
    }

    // --- Fullscreen staged shrink/hide (round 3, actual-size in round 4) ---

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

        val tight = staged(available42 = 191f, available36 = 168f)
        assertEquals(36f, tight.buttonSizeDp, 0f)
        assertTrue(tight.showFullscreenButton && tight.showZoomButtons)
        assertTrue(tight.showMyLocationButton)
    }

    @Test
    fun fullscreenButtonsHideInOrderFullscreenZoomMyLocation() {
        // Hide fullscreen first (3 buttons at 36dp = 132); menu tile remains.
        val noFullscreen = staged(available42 = 100f, available36 = 132f)
        assertFalse(noFullscreen.showFullscreenButton)
        assertTrue(noFullscreen.showZoomButtons)
        assertTrue(noFullscreen.showMyLocationButton)

        // Then zoom (my-location alone = 36).
        val noZoom = staged(available42 = 100f, available36 = 36f)
        assertFalse(noZoom.showFullscreenButton)
        assertFalse(noZoom.showZoomButtons)
        assertTrue(noZoom.showMyLocationButton)

        // Then my-location too; the menu button (not decided here) stays.
        val none = staged(available42 = 100f, available36 = 35f)
        assertFalse(none.showFullscreenButton)
        assertFalse(none.showZoomButtons)
        assertFalse(none.showMyLocationButton)
    }

    @Test
    fun noFullscreenButtonVariantStillStagesZoomAndLocation() {
        val decision = staged(
            available42 = 100f,
            available36 = 100f,
            hasFullscreen = false,
            isExit = false,
        )
        assertFalse(decision.showFullscreenButton)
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
