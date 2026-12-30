package io.github.myurar1a.moyorie.feature.home

/** Where the two map-control clusters go for one geometry snapshot. */
data class MapControlLayoutDecision(
    /** True: top cluster (menu / layers / compass / clear-track) at top-start. */
    val topClusterAtStart: Boolean,
    /** False: bottom-end cluster (zoom / my-location / fullscreen) hidden. */
    val showBottomCluster: Boolean,
)

/**
 * Pure collision prediction for the map-control clusters (UX round 2).
 *
 * Coordinates are dp in the map area, origin top-start. The caller passes
 * the *current* drawer height (mid-drag included), not the settled stage,
 * so clusters react while the drawer is still moving.
 *
 * Rules, in order:
 * 1. Drawer at (or within [EXPAND_EPSILON_DP] of) its expanded height:
 *    the bottom cluster is hidden; it would sit on top of the drawer list.
 * 2. Multi-window (split / freeform / bubble): the top cluster always
 *    moves to top-start, whatever the geometry says.
 * 3. Otherwise, if the bottom cluster (rising with the drawer, or in a
 *    short window) would overlap the top cluster on the end side, the top
 *    cluster moves to top-start.
 * 4. If the bottom cluster would still overlap something after that move
 *    — the full-width top obstruction (status card / fullscreen bar), or
 *    the moved top cluster itself in a very narrow window — the bottom
 *    cluster is hidden. It is always the last thing to disappear: moving
 *    the top cluster is tried first.
 */
object MapControlLayoutLogic {

    const val BUTTON_SIZE_DP = 48f
    const val BUTTON_SPACING_DP = 8f

    /** Horizontal margin between a cluster and the map edge. */
    const val EDGE_MARGIN_DP = 12f

    /** Minimum clear gap kept between clusters / obstructions. */
    const val MIN_GAP_DP = 8f

    /** Drawer within this distance of expanded counts as expanded. */
    const val EXPAND_EPSILON_DP = 1f

    /** Height of a vertical cluster of [buttonCount] round buttons. */
    fun clusterHeightDp(buttonCount: Int): Float =
        if (buttonCount <= 0) {
            0f
        } else {
            buttonCount * BUTTON_SIZE_DP + (buttonCount - 1) * BUTTON_SPACING_DP
        }

    /**
     * @param topClusterTopDp distance from the map top to the top cluster.
     * @param bottomClusterBottomMarginDp distance from the container bottom
     *   to the bottom cluster, excluding the drawer height itself (the
     *   cluster rides on top of the drawer).
     * @param drawerVisibleHeightDp current visible drawer height, 0 when
     *   the drawer is not shown.
     * @param drawerExpandedHeightDp expanded drawer height, 0 when the
     *   drawer is not shown (disables rule 1).
     * @param topObstructionBottomDp bottom edge of the full-width top
     *   obstruction (status card / fullscreen bar), 0 when there is none.
     */
    fun decide(
        containerWidthDp: Float,
        containerHeightDp: Float,
        inMultiWindow: Boolean,
        topClusterTopDp: Float,
        topClusterHeightDp: Float,
        bottomClusterHeightDp: Float,
        bottomClusterBottomMarginDp: Float,
        drawerVisibleHeightDp: Float,
        drawerExpandedHeightDp: Float,
        topObstructionBottomDp: Float,
    ): MapControlLayoutDecision {
        val topClusterBottomDp = topClusterTopDp + topClusterHeightDp
        val bottomClusterBottomDp =
            containerHeightDp - drawerVisibleHeightDp - bottomClusterBottomMarginDp
        val bottomClusterTopDp = bottomClusterBottomDp - bottomClusterHeightDp

        val drawerExpanded = drawerExpandedHeightDp > 0f &&
            drawerVisibleHeightDp >= drawerExpandedHeightDp - EXPAND_EPSILON_DP

        // Vertical overlap between the two clusters if both stay on the
        // end side (they share the same x range there).
        val clustersOverlapVertically =
            bottomClusterTopDp < topClusterBottomDp + MIN_GAP_DP &&
                bottomClusterBottomDp > topClusterTopDp - MIN_GAP_DP

        val topClusterAtStart = inMultiWindow || clustersOverlapVertically

        if (drawerExpanded) {
            return MapControlLayoutDecision(
                topClusterAtStart = topClusterAtStart,
                showBottomCluster = false,
            )
        }

        // After moving the top cluster to the start side it can still
        // overlap the bottom cluster horizontally in a narrow window.
        val movedTopOverlapsBottom = topClusterAtStart && clustersOverlapVertically &&
            EDGE_MARGIN_DP + BUTTON_SIZE_DP + MIN_GAP_DP >
            containerWidthDp - EDGE_MARGIN_DP - BUTTON_SIZE_DP

        val bottomOverlapsTopObstruction = topObstructionBottomDp > 0f &&
            bottomClusterTopDp < topObstructionBottomDp + MIN_GAP_DP

        return MapControlLayoutDecision(
            topClusterAtStart = topClusterAtStart,
            showBottomCluster = !movedTopOverlapsBottom && !bottomOverlapsTopObstruction,
        )
    }
}
