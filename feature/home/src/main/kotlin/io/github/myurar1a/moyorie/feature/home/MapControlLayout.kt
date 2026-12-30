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

/** Bottom-cluster button visibility/size decision for fullscreen. */
data class FullscreenButtonDecision(
    /** Button edge length in dp (42 normally, 36 when space is tight). */
    val buttonSizeDp: Float,
    val showFullscreenButton: Boolean,
    val showZoomButtons: Boolean,
    val showMyLocationButton: Boolean,
    /**
     * True when the bottom fullscreen-exit button had to be hidden, so
     * the exit action is promoted to the top of the menu sheet instead.
     */
    val exitPromotedToMenuTop: Boolean,
)

/**
 * Pure staged shrink/hide decision for the bottom control cluster in
 * fullscreen (UX round 3). Buttons start at 42dp, shrink to 36dp, then
 * hide in the order fullscreen -> zoom -> my-location. The menu button
 * (top cluster) is never hidden by this logic; when the exit button is
 * hidden the caller promotes "フルスクリーン解除" to the menu top.
 *
 * The caller passes the vertical space available to the bottom cluster
 * at each button size (the top cluster shrinks with the same size, so
 * the available space differs slightly between the two).
 */
object FullscreenButtonLayoutLogic {

    const val FULLSCREEN_BUTTON_SIZE_DP = 42f
    const val FULLSCREEN_BUTTON_SIZE_SMALL_DP = 36f
    const val BUTTON_SPACING_DP = 8f

    fun clusterHeightDp(buttonCount: Int, buttonSizeDp: Float): Float =
        if (buttonCount <= 0) {
            0f
        } else {
            buttonCount * buttonSizeDp + (buttonCount - 1) * BUTTON_SPACING_DP
        }

    /**
     * @param hasFullscreenButton a fullscreen enter/exit button belongs
     *   in the bottom cluster (manual fullscreen exit; auto fullscreen
     *   has none there to begin with).
     * @param fullscreenButtonIsExit that button exits fullscreen, so
     *   hiding it must promote the exit action to the menu top.
     */
    fun decide(
        availableHeightAt42Dp: Float,
        availableHeightAt36Dp: Float,
        zoomButtonsVisible: Boolean,
        hasFullscreenButton: Boolean,
        fullscreenButtonIsExit: Boolean,
    ): FullscreenButtonDecision {
        // (size, showFullscreen, showZoom, showMyLocation) in shrink order.
        val stages = listOf(
            Stage(FULLSCREEN_BUTTON_SIZE_DP, true, true, true),
            Stage(FULLSCREEN_BUTTON_SIZE_SMALL_DP, true, true, true),
            Stage(FULLSCREEN_BUTTON_SIZE_SMALL_DP, false, true, true),
            Stage(FULLSCREEN_BUTTON_SIZE_SMALL_DP, false, false, true),
            Stage(FULLSCREEN_BUTTON_SIZE_SMALL_DP, false, false, false),
        )
        for (stage in stages) {
            val showFullscreen = stage.showFullscreen && hasFullscreenButton
            val showZoom = stage.showZoom && zoomButtonsVisible
            val count = (if (showZoom) 2 else 0) +
                (if (stage.showMyLocation) 1 else 0) +
                (if (showFullscreen) 1 else 0)
            val available = if (stage.sizeDp == FULLSCREEN_BUTTON_SIZE_DP) {
                availableHeightAt42Dp
            } else {
                availableHeightAt36Dp
            }
            if (clusterHeightDp(count, stage.sizeDp) <= available) {
                return FullscreenButtonDecision(
                    buttonSizeDp = stage.sizeDp,
                    showFullscreenButton = showFullscreen,
                    showZoomButtons = showZoom,
                    showMyLocationButton = stage.showMyLocation,
                    exitPromotedToMenuTop = hasFullscreenButton &&
                        fullscreenButtonIsExit && !showFullscreen,
                )
            }
        }
        // Even an empty cluster "does not fit" (negative space): hide all
        // bottom buttons; the menu button still offers the exit.
        return FullscreenButtonDecision(
            buttonSizeDp = FULLSCREEN_BUTTON_SIZE_SMALL_DP,
            showFullscreenButton = false,
            showZoomButtons = false,
            showMyLocationButton = false,
            exitPromotedToMenuTop = hasFullscreenButton && fullscreenButtonIsExit,
        )
    }

    private data class Stage(
        val sizeDp: Float,
        val showFullscreen: Boolean,
        val showZoom: Boolean,
        val showMyLocation: Boolean,
    )
}
