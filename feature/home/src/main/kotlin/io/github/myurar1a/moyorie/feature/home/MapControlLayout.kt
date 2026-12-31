package io.github.myurar1a.moyorie.feature.home

/** Where the map-control clusters go for one geometry snapshot. */
data class MapControlLayoutDecision(
    /**
     * Legacy field kept for call-site compatibility; always false since
     * UX round 4 (menu is fixed top-start, layers/compass top-end).
     */
    val topClusterAtStart: Boolean = false,
    /** False: bottom-end cluster (zoom / my-location / fullscreen) hidden. */
    val showBottomCluster: Boolean,
    /** False: only the bottom fullscreen shortcut is dropped (menu route remains). */
    val showFullscreenButton: Boolean = true,
)

/**
 * Pure collision prediction for the map-control clusters (UX round 4).
 *
 * The menu button is always fixed at top-start and the layers/compass
 * cluster at top-end, so nothing moves sideways any more. The only
 * question is whether the bottom-end cluster (zoom / my-location /
 * fullscreen shortcut), riding on top of the drawer, actually overlaps
 * the top-end cluster or the full-width top bar at its real size:
 *
 * 1. Drawer at (or within [EXPAND_EPSILON_DP] of) its expanded height:
 *    the bottom cluster is hidden; it would sit on the drawer list.
 * 2. Otherwise the bottom cluster shows until its top edge would cross
 *    the top-end cluster's bottom edge (plus [MIN_GAP_DP]) or the top
 *    bar's bottom edge. No conservative whole-cluster subtraction: the
 *    caller passes the real heights of what is actually on the end side.
 * 3. If only the fullscreen shortcut makes it overflow, that button
 *    alone is dropped; the menu tile remains the route to fullscreen.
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
     * @param topClusterTopDp distance from the map top to the top-end
     *   cluster (layers/compass only; the menu is on the start side).
     * @param bottomClusterBottomMarginDp distance from the container
     *   bottom to the bottom cluster, excluding the drawer height.
     * @param drawerVisibleHeightDp current visible drawer height.
     * @param drawerExpandedHeightDp expanded drawer height (0 disables
     *   the expanded rule).
     * @param topObstructionBottomDp bottom edge of the full-width top
     *   bar, 0 when there is none.
     * @param bottomClusterHeightWithoutFullscreenDp bottom cluster height
     *   with the fullscreen shortcut removed; defaults to the full
     *   height (shortcut never dropped separately).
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
        bottomClusterHeightWithoutFullscreenDp: Float = bottomClusterHeightDp,
    ): MapControlLayoutDecision {
        val drawerExpanded = drawerExpandedHeightDp > 0f &&
            drawerVisibleHeightDp >= drawerExpandedHeightDp - EXPAND_EPSILON_DP
        if (drawerExpanded) {
            return MapControlLayoutDecision(
                showBottomCluster = false,
                showFullscreenButton = false,
            )
        }
        val bottomClusterBottomDp =
            containerHeightDp - drawerVisibleHeightDp - bottomClusterBottomMarginDp
        val clearTopDp = maxOf(
            topClusterTopDp + topClusterHeightDp,
            topObstructionBottomDp,
        ) + MIN_GAP_DP
        fun fits(heightDp: Float): Boolean =
            bottomClusterBottomDp - heightDp >= clearTopDp
        return when {
            fits(bottomClusterHeightDp) -> MapControlLayoutDecision(
                showBottomCluster = true,
                showFullscreenButton = true,
            )
            bottomClusterHeightWithoutFullscreenDp < bottomClusterHeightDp &&
                fits(bottomClusterHeightWithoutFullscreenDp) ->
                MapControlLayoutDecision(
                    showBottomCluster = true,
                    showFullscreenButton = false,
                )
            else -> MapControlLayoutDecision(
                showBottomCluster = false,
                showFullscreenButton = false,
            )
        }
    }
}

/** Bottom-cluster button visibility/size decision for fullscreen. */
data class FullscreenButtonDecision(
    /** Button edge length in dp (42 normally, 36 when space is tight). */
    val buttonSizeDp: Float,
    val showFullscreenButton: Boolean,
    val showZoomButtons: Boolean,
    val showMyLocationButton: Boolean,
)

/**
 * Pure staged shrink/hide decision for the bottom control cluster in
 * fullscreen (UX round 3). Buttons start at 42dp, shrink to 36dp, then
 * hide in the order fullscreen -> zoom -> my-location. The menu button
 * (top-start) is never hidden by this logic; the fullscreen tile in
 * the menu (fixed position, start/exit toggle) is always available, so
 * the bottom button is only a shortcut shown when it actually fits
 * (UX round 4: no menu promotion logic).
 *
 * The caller passes the vertical space actually available to the
 * bottom cluster at each button size: container height minus the top
 * bar, the real top-end cluster height at that size, gaps and the
 * bottom margin. Nothing else is subtracted.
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
     * @param hasFullscreenButton a fullscreen enter/exit shortcut
     *   belongs in the bottom cluster.
     * @param fullscreenButtonIsExit legacy, ignored (kept for callers).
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
                    showMyLocationButton = stage.showMyLocation)
            }
        }
        // Even an empty cluster "does not fit" (negative space): hide all
        // bottom buttons; the menu button still offers the exit.
        return FullscreenButtonDecision(
            buttonSizeDp = FULLSCREEN_BUTTON_SIZE_SMALL_DP,
            showFullscreenButton = false,
            showZoomButtons = false,
            showMyLocationButton = false)
    }

    private data class Stage(
        val sizeDp: Float,
        val showFullscreen: Boolean,
        val showZoom: Boolean,
        val showMyLocation: Boolean,
    )
}
