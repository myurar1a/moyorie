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
}
