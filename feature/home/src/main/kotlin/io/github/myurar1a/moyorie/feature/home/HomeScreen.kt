package io.github.myurar1a.moyorie.feature.home

import androidx.compose.animation.core.exponentialDecay
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.AnchoredDraggableState
import androidx.compose.foundation.gestures.animateTo
import androidx.compose.foundation.gestures.DraggableAnchors
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.anchoredDraggable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FloatingActionButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SmallFloatingActionButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.unit.Velocity
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import io.github.myurar1a.moyorie.core.map.MapCallbacks
import io.github.myurar1a.moyorie.core.map.MapCameraLogic
import io.github.myurar1a.moyorie.core.map.MapCameraState
import io.github.myurar1a.moyorie.core.map.MapClusterSelection
import io.github.myurar1a.moyorie.core.map.MapRenderer
import io.github.myurar1a.moyorie.core.model.BoundingBox
import io.github.myurar1a.moyorie.core.model.EkimemoAttr
import io.github.myurar1a.moyorie.core.model.MapEngine
import io.github.myurar1a.moyorie.core.model.NearbyStation
import io.github.myurar1a.moyorie.core.model.Station
import io.github.myurar1a.moyorie.core.model.StationPinColorMode
import io.github.myurar1a.moyorie.core.model.TrackingState
import io.github.myurar1a.moyorie.feature.tracking.TrackingNotifications
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.roundToInt
import kotlinx.coroutines.launch

@Composable
fun HomeScreen(
    uiState: HomeUiState,
    renderer: MapRenderer,
    onStart: () -> Unit,
    onPause: () -> Unit,
    onResume: () -> Unit,
    onStop: () -> Unit,
    onToggleLines: () -> Unit,
    onToggleVoronoi: () -> Unit,
    onToggleDistanceCircles: () -> Unit,
    onSetMapEngine: (MapEngine) -> Unit,
    onToggleShowArchived: () -> Unit,
    onToggleShowExtraClosed: () -> Unit,
    onMyLocationClicked: () -> Unit,
    onResetNorth: () -> Unit,
    onClearTrack: () -> Unit,
    onCameraMoved: (MapCameraState, BoundingBox?) -> Unit,
    onUserCameraGesture: () -> Unit,
    onClusterTapped: (MapClusterSelection) -> Unit,
    onStyleLoadFailed: (String) -> Unit,
    onRetryMapStyle: () -> Unit,
    onDismissError: () -> Unit,
    onDismissStyleError: () -> Unit,
    onSelectStation: (Station) -> Unit,
    onClearSelection: () -> Unit,
    onToggleManualAccess: (Station) -> Unit,
    onToggleTarget: (Station) -> Unit,
    onSearchQueryChanged: (String) -> Unit,
    modifier: Modifier = Modifier,
    isFullscreen: Boolean = false,
    /** Fullscreen entered manually: exit button sits in the bottom cluster. */
    isManualFullscreen: Boolean = false,
    /** Fullscreen only from multi-window auto entry: exit lives atop the menu. */
    isAutoOnlyFullscreen: Boolean = false,
    /** Split / freeform / bubble: top control cluster moves to top-start. */
    inMultiWindow: Boolean = false,
    onEnterFullscreen: () -> Unit = {},
    onExitFullscreen: () -> Unit = {},
    onNavigateTab: (String) -> Unit = {},
    onZoomBy: (Double) -> Unit = {},
    onBearingChanged: (Double) -> Unit = {},
    onSetPinColorMode: (StationPinColorMode) -> Unit = {},
    onSetPinAttrOutlineEnabled: (Boolean) -> Unit = {},
    onSetAccessedFillEnabled: (Boolean) -> Unit = {},
    onSetAccessedFillColor: (String, Float) -> Unit = { _, _ -> },
    onSetZoomButtonsVisible: (Boolean) -> Unit = {},
    onDismissOneShot: () -> Unit = {},
) {
    HomeScreenContent(
        uiState = uiState,
        mapContent = { mapMod ->
            renderer.Render(
                // Camera/command/retry are merged from the latest UI state so
                // a programmatic move or follow update is not delayed until
                // the next (potentially heavy) overlay data refresh.
                payload = uiState.mapPayload.copy(
                    camera = uiState.camera,
                    cameraCommand = uiState.cameraCommand,
                    styleRetrySequence = uiState.styleRetrySequence,
                ),
                callbacks = MapCallbacks(
                    onCameraMoved = onCameraMoved,
                    onUserCameraGesture = onUserCameraGesture,
                    onBearingChanged = onBearingChanged,
                    onClusterTapped = onClusterTapped,
                    onStyleLoadFailed = onStyleLoadFailed,
                ),
                modifier = mapMod,
            )
        },
        onStart = onStart,
        onPause = onPause,
        onResume = onResume,
        onStop = onStop,
        onToggleLines = onToggleLines,
        onToggleVoronoi = onToggleVoronoi,
        onToggleDistanceCircles = onToggleDistanceCircles,
        onSetMapEngine = onSetMapEngine,
        onToggleShowArchived = onToggleShowArchived,
        onToggleShowExtraClosed = onToggleShowExtraClosed,
        onMyLocationClicked = onMyLocationClicked,
        onResetNorth = onResetNorth,
        onClearTrack = onClearTrack,
        onSelectStation = onSelectStation,
        onClearSelection = onClearSelection,
        onToggleManualAccess = onToggleManualAccess,
        onToggleTarget = onToggleTarget,
        onSearchQueryChanged = onSearchQueryChanged,
        onRetryMapStyle = onRetryMapStyle,
        onDismissError = onDismissError,
        onDismissStyleError = onDismissStyleError,
        isFullscreen = isFullscreen,
        isManualFullscreen = isManualFullscreen,
        isAutoOnlyFullscreen = isAutoOnlyFullscreen,
        inMultiWindow = inMultiWindow,
        onEnterFullscreen = onEnterFullscreen,
        onExitFullscreen = onExitFullscreen,
        onNavigateTab = onNavigateTab,
        onZoomBy = onZoomBy,
        onSetPinColorMode = onSetPinColorMode,
        onSetPinAttrOutlineEnabled = onSetPinAttrOutlineEnabled,
        onSetAccessedFillEnabled = onSetAccessedFillEnabled,
        onSetAccessedFillColor = onSetAccessedFillColor,
        onSetZoomButtonsVisible = onSetZoomButtonsVisible,
        onDismissOneShot = onDismissOneShot,
        modifier = modifier,
    )
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun HomeScreenContent(
    uiState: HomeUiState,
    mapContent: @Composable (Modifier) -> Unit,
    onStart: () -> Unit,
    onPause: () -> Unit,
    onResume: () -> Unit,
    onStop: () -> Unit,
    onToggleLines: () -> Unit,
    onToggleVoronoi: () -> Unit,
    onToggleDistanceCircles: () -> Unit,
    onSetMapEngine: (MapEngine) -> Unit,
    onToggleShowArchived: () -> Unit,
    onToggleShowExtraClosed: () -> Unit,
    onMyLocationClicked: () -> Unit,
    onResetNorth: () -> Unit,
    onClearTrack: () -> Unit,
    onSelectStation: (Station) -> Unit,
    onClearSelection: () -> Unit,
    onToggleManualAccess: (Station) -> Unit,
    onToggleTarget: (Station) -> Unit,
    onSearchQueryChanged: (String) -> Unit,
    onRetryMapStyle: () -> Unit = {},
    onDismissError: () -> Unit = {},
    onDismissStyleError: () -> Unit = {},
    isFullscreen: Boolean = false,
    isManualFullscreen: Boolean = false,
    isAutoOnlyFullscreen: Boolean = false,
    inMultiWindow: Boolean = false,
    onEnterFullscreen: () -> Unit = {},
    onExitFullscreen: () -> Unit = {},
    onNavigateTab: (String) -> Unit = {},
    onZoomBy: (Double) -> Unit = {},
    onSetPinColorMode: (StationPinColorMode) -> Unit = {},
    onSetPinAttrOutlineEnabled: (Boolean) -> Unit = {},
    onSetAccessedFillEnabled: (Boolean) -> Unit = {},
    onSetAccessedFillColor: (String, Float) -> Unit = { _, _ -> },
    onSetZoomButtonsVisible: (Boolean) -> Unit = {},
    onDismissOneShot: () -> Unit = {},
    modifier: Modifier = Modifier,
) {
    var showLayersSheet by rememberSaveable { mutableStateOf(false) }
    var showSearchSheet by rememberSaveable { mutableStateOf(false) }
    var showFullscreenMenu by rememberSaveable { mutableStateOf(false) }
    var showPinColorModeSheet by rememberSaveable { mutableStateOf(false) }
    var showFillColorSheet by rememberSaveable { mutableStateOf(false) }
    // Station whose access record is pending removal confirmation.
    var pendingAccessRemoval by remember { mutableStateOf<Station?>(null) }
    val requestToggleAccess: (Station) -> Unit = { station ->
        if (station.stationId in uiState.accessedStationIds) {
            pendingAccessRemoval = station
        } else {
            onToggleManualAccess(station)
        }
    }
    val scope = rememberCoroutineScope()
    val density = LocalDensity.current

    Surface(
        modifier = modifier.fillMaxSize(),
        color = MaterialTheme.colorScheme.background,
    ) {
        BoxWithConstraints(modifier = Modifier.fillMaxSize().clipToBounds()) {
            val outerMaxHeight = maxHeight
            val isWideLandscape = maxWidth >= 720.dp && maxWidth > maxHeight
            val isBubbleCompact = maxHeight < 520.dp
            // Peek stays at the current 92dp (60dp in bubble-compact).
            val peekHeight = if (isBubbleCompact) 60.dp else 92.dp
            val containerHeightPx = with(density) { outerMaxHeight.toPx() }
            val peekHeightPx = with(density) { peekHeight.toPx() }
            val expandedHeightPx = containerHeightPx * 0.72f
            val anchorOffsets = remember(containerHeightPx, peekHeightPx) {
                HomeMapLogic.drawerAnchorOffsetsPx(containerHeightPx, peekHeightPx)
            }
            val drawerAnchors = remember(anchorOffsets) {
                DraggableAnchors {
                    BottomSheetStage.EXPANDED at (anchorOffsets[BottomSheetStage.EXPANDED] ?: 0f)
                    BottomSheetStage.HALF at (anchorOffsets[BottomSheetStage.HALF] ?: 0f)
                    BottomSheetStage.COLLAPSED at (anchorOffsets[BottomSheetStage.COLLAPSED] ?: 0f)
                }
            }
            val drawerState = remember {
                AnchoredDraggableState(
                    initialValue = BottomSheetStage.COLLAPSED,
                    anchors = drawerAnchors,
                    positionalThreshold = { distance ->
                        maxOf(
                            distance * HomeMapLogic.DRAWER_POSITIONAL_THRESHOLD_FRACTION,
                            with(density) { HomeMapLogic.DRAWER_MIN_POSITIONAL_THRESHOLD_DP.dp.toPx() },
                        )
                    },
                    velocityThreshold = {
                        with(density) { HomeMapLogic.DRAWER_VELOCITY_THRESHOLD_DP_PER_SEC.dp.toPx() }
                    },
                    snapAnimationSpec = spring(),
                    decayAnimationSpec = exponentialDecay(),
                )
            }
            LaunchedEffect(drawerAnchors) { drawerState.updateAnchors(drawerAnchors) }
            val drawerNestedScroll = remember(drawerState) {
                DrawerNestedScrollConnection(drawerState)
            }
            // The drawer is hidden while stopped (map gets the space), kept
            // while paused (nearby context is still valid), and kept in
            // selection mode even when stopped.
            val showDrawer = !isFullscreen && !isWideLandscape &&
                (uiState.tracking.trackingState != TrackingState.Stopped || uiState.isSelectionMode)
            val collapsedOffsetPx = anchorOffsets[BottomSheetStage.COLLAPSED] ?: 0f

            // Visible drawer height, read in the layout phase via offset
            // lambdas so dragging does not recompose the controls per frame.
            fun visibleDrawerHeightPx(): Float {
                if (!showDrawer) return 0f
                val offset = drawerState.offset.takeIf { it.isFinite() } ?: collapsedOffsetPx
                return (expandedHeightPx - offset).coerceAtLeast(0f)
            }

            // Control-cluster placement (UX round 2): multi-window always
            // moves the top cluster to top-start; otherwise a geometry
            // prediction on the *current* drawer height decides, hiding
            // the bottom cluster only when moving the top one is not
            // enough (and always at drawer-expanded). derivedStateOf
            // keeps drag frames from recomposing unless the discrete
            // decision actually flips.
            val controlsTopPaddingDp = when {
                isFullscreen -> FULLSCREEN_BAR_HEIGHT_DP + 16
                isWideLandscape -> 12
                else -> 84
            }
            val topClusterButtonCount = (if (isFullscreen) 1 else 0) + 1 +
                (if (MapCameraLogic.bearingDifference(uiState.camera.bearing, 0.0) > 1.0) 1 else 0) +
                (if (uiState.showingTrackPoints) 1 else 0)
            val bottomClusterButtonCount =
                (if (uiState.settings.zoomButtonsVisible) 2 else 0) + 1 +
                    (if (!isFullscreen || isManualFullscreen) 1 else 0)
            val mapAreaWidthDp = if (isWideLandscape && !isFullscreen) {
                (maxWidth - 340.dp).value
            } else {
                maxWidth.value
            }
            val controlLayout by remember(
                inMultiWindow,
                controlsTopPaddingDp,
                topClusterButtonCount,
                bottomClusterButtonCount,
                mapAreaWidthDp,
                outerMaxHeight,
                showDrawer,
                expandedHeightPx,
            ) {
                derivedStateOf {
                    MapControlLayoutLogic.decide(
                        containerWidthDp = mapAreaWidthDp,
                        containerHeightDp = outerMaxHeight.value,
                        inMultiWindow = inMultiWindow,
                        topClusterTopDp = controlsTopPaddingDp.toFloat(),
                        topClusterHeightDp =
                            MapControlLayoutLogic.clusterHeightDp(topClusterButtonCount),
                        bottomClusterHeightDp =
                            MapControlLayoutLogic.clusterHeightDp(bottomClusterButtonCount),
                        // 12dp bottom padding + 8dp gap above the drawer.
                        bottomClusterBottomMarginDp = 20f,
                        drawerVisibleHeightDp = with(density) {
                            visibleDrawerHeightPx().toDp().value
                        },
                        drawerExpandedHeightDp = if (showDrawer) {
                            with(density) { expandedHeightPx.toDp().value }
                        } else {
                            0f
                        },
                        // Status card / fullscreen bar bottom edge: the
                        // cluster top padding already clears it by ~8dp.
                        topObstructionBottomDp =
                            (controlsTopPaddingDp - 8).coerceAtLeast(0).toFloat(),
                    )
                }
            }

            if (isWideLandscape) {
                Row(modifier = Modifier.fillMaxSize()) {
                    if (!isFullscreen) {
                        Surface(
                            modifier = Modifier
                                .width(340.dp)
                                .fillMaxHeight(),
                            color = if (uiState.isSelectionMode) {
                                MaterialTheme.colorScheme.secondaryContainer
                            } else {
                                MaterialTheme.colorScheme.surface
                            },
                            tonalElevation = 2.dp,
                        ) {
                            Column(
                                modifier = Modifier
                                    .statusBarsPadding()
                                    .padding(12.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                CompactStatusBar(
                                    uiState = uiState,
                                    onStart = onStart,
                                    onPause = onPause,
                                    onResume = onResume,
                                    onStop = onStop,
                                    onOpenSearch = { showSearchSheet = true },
                                )
                                OneShotChip(uiState = uiState, onDismiss = onDismissOneShot)
                                uiState.selectedStation?.let { selected ->
                                    StationCalloutCard(
                                        uiState = uiState,
                                        station = selected,
                                        candidates = uiState.selectedClusterStations,
                                        distanceFromGpsMeters = uiState.selectedDistanceFromGpsMeters,
                                        isAccessed = selected.stationId in uiState.accessedStationIds,
                                        isTarget = selected.stationId in uiState.targetStationIds,
                                        onSelectCandidate = onSelectStation,
                                        onToggleAccess = { requestToggleAccess(selected) },
                                        onToggleTarget = { onToggleTarget(selected) },
                                        onClose = onClearSelection,
                                    )
                                }
                                HorizontalDivider()
                                NearbySheetHeader(
                                    uiState = uiState,
                                    onReturnToCurrentLocation = onMyLocationClicked,
                                )
                                NearbyStationList(
                                    stations = uiState.nearbyStations,
                                    onClickStation = { onSelectStation(it.station) },
                                    modifier = Modifier.weight(1f),
                                )
                            }
                        }
                    }
                    Box(modifier = Modifier.weight(1f).fillMaxHeight()) {
                        mapContent(Modifier.fillMaxSize())
                        if (isFullscreen) {
                            FullscreenStatusBar(
                                uiState = uiState,
                                onStart = onStart,
                                onPause = onPause,
                                onResume = onResume,
                                onStop = onStop,
                                modifier = Modifier
                                    .align(Alignment.TopCenter)
                                    .fillMaxWidth()
                                    .statusBarsPadding()
                                    .padding(horizontal = 12.dp, vertical = 8.dp),
                            )
                        }
                        MapControls(
                            uiState = uiState,
                            isFullscreen = isFullscreen,
                            isManualFullscreen = isManualFullscreen,
                            layout = controlLayout,
                            onResetNorth = onResetNorth,
                            onOpenLayers = { showLayersSheet = true },
                            onOpenMenu = { showFullscreenMenu = true },
                            onMyLocation = onMyLocationClicked,
                            onClearTrack = onClearTrack,
                            onZoomBy = onZoomBy,
                            onEnterFullscreen = onEnterFullscreen,
                            onExitFullscreen = onExitFullscreen,
                            bottomOffsetPx = { 0f },
                            topPaddingDp = controlsTopPaddingDp,
                        )
                    }
                }
            } else {
                Box(modifier = Modifier.fillMaxSize()) {
                    mapContent(Modifier.fillMaxSize())

                    // Top status card (hidden in fullscreen) + small chips.
                    Column(
                        modifier = Modifier
                            .align(Alignment.TopCenter)
                            .fillMaxWidth()
                            .statusBarsPadding()
                            .padding(horizontal = 12.dp, vertical = 8.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        if (isFullscreen) {
                            // Thin nearest-station / control bar stays in
                            // fullscreen (auto and manual alike).
                            FullscreenStatusBar(
                                uiState = uiState,
                                onStart = onStart,
                                onPause = onPause,
                                onResume = onResume,
                                onStop = onStop,
                                modifier = Modifier.fillMaxWidth(),
                            )
                        } else {
                            CompactStatusBar(
                                uiState = uiState,
                                onStart = onStart,
                                onPause = onPause,
                                onResume = onResume,
                                onStop = onStop,
                                onOpenSearch = { showSearchSheet = true },
                            )
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            if (uiState.voronoiSuppressedReason != null) {
                                SmallPill(text = "※広域表示のためボロノイ図を一時抑止中")
                            }
                            if (uiState.attributeColorFallbackActive) {
                                SmallPill(text = "駅メモ属性未取得のためアクセス状態の色で表示中")
                            }
                        }
                        OneShotChip(uiState = uiState, onDismiss = onDismissOneShot)
                    }

                    // Google Maps-style controls: layers/compass top-right,
                    // [+]/[-]/my-location/fullscreen bottom-right.
                    MapControls(
                        uiState = uiState,
                        isFullscreen = isFullscreen,
                        isManualFullscreen = isManualFullscreen,
                        layout = controlLayout,
                        onResetNorth = onResetNorth,
                        onOpenLayers = { showLayersSheet = true },
                        onOpenMenu = { showFullscreenMenu = true },
                        onMyLocation = onMyLocationClicked,
                        onClearTrack = onClearTrack,
                        onZoomBy = onZoomBy,
                        onEnterFullscreen = onEnterFullscreen,
                        onExitFullscreen = onExitFullscreen,
                        bottomOffsetPx = { visibleDrawerHeightPx() },
                        topPaddingDp = controlsTopPaddingDp,
                    )

                    // Station callout above the drawer in selection mode.
                    uiState.selectedStation?.let { selected ->
                        StationCalloutCard(
                            uiState = uiState,
                            station = selected,
                            candidates = uiState.selectedClusterStations,
                            distanceFromGpsMeters = uiState.selectedDistanceFromGpsMeters,
                            isAccessed = selected.stationId in uiState.accessedStationIds,
                            isTarget = selected.stationId in uiState.targetStationIds,
                            onSelectCandidate = onSelectStation,
                            onToggleAccess = { requestToggleAccess(selected) },
                            onToggleTarget = { onToggleTarget(selected) },
                            onClose = onClearSelection,
                            modifier = Modifier
                                .align(Alignment.BottomCenter)
                                .fillMaxWidth()
                                .padding(horizontal = 12.dp)
                                .offset {
                                    IntOffset(
                                        0,
                                        -(visibleDrawerHeightPx() + with(density) { 8.dp.toPx() }).roundToInt(),
                                    )
                                },
                        )
                    }

                    // AnchoredDraggable drawer: fixed expanded height,
                    // translationY-driven, finger-following with spring snap.
                    if (showDrawer) {
                        Surface(
                            modifier = Modifier
                                .align(Alignment.BottomCenter)
                                .fillMaxWidth()
                                .height(outerMaxHeight * 0.72f)
                                .offset {
                                    val offset = drawerState.offset.takeIf { it.isFinite() }
                                        ?: collapsedOffsetPx
                                    IntOffset(0, offset.roundToInt())
                                },
                            shape = RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp),
                            color = if (uiState.isSelectionMode) {
                                MaterialTheme.colorScheme.secondaryContainer
                            } else {
                                MaterialTheme.colorScheme.surface
                            },
                            tonalElevation = 6.dp,
                            shadowElevation = 6.dp,
                        ) {
                            Column(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .nestedScroll(drawerNestedScroll)
                                    .padding(horizontal = 16.dp, vertical = 6.dp),
                            ) {
                                Column(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .anchoredDraggable(drawerState, Orientation.Vertical)
                                        .semantics {
                                            role = Role.Button
                                            stateDescription = when (drawerState.currentValue) {
                                                BottomSheetStage.COLLAPSED -> "周辺駅ドロワー 折りたたみ"
                                                BottomSheetStage.HALF -> "周辺駅ドロワー 半分展開"
                                                BottomSheetStage.EXPANDED -> "周辺駅ドロワー 全展開"
                                            }
                                            onClick(label = "展開・折りたたみ") {
                                                scope.launch {
                                                    drawerState.animateTo(
                                                        HomeMapLogic.nextDrawerStage(drawerState.currentValue),
                                                    )
                                                }
                                                true
                                            }
                                        }
                                        .clickable {
                                            scope.launch {
                                                drawerState.animateTo(
                                                    HomeMapLogic.nextDrawerStage(drawerState.currentValue),
                                                )
                                            }
                                        },
                                    horizontalAlignment = Alignment.CenterHorizontally,
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .padding(vertical = 4.dp)
                                            .width(36.dp)
                                            .height(4.dp)
                                            .clip(CircleShape)
                                            .background(MaterialTheme.colorScheme.outlineVariant),
                                    )
                                    NearbySheetHeader(
                                        uiState = uiState,
                                        onReturnToCurrentLocation = onMyLocationClicked,
                                    )
                                    uiState.nearbyStations.firstOrNull()?.let { first ->
                                        Text(
                                            text = "${first.station.name}（${first.station.primaryLineName}） / " +
                                                TrackingNotifications.formatDistance(first.distanceMeters),
                                            style = MaterialTheme.typography.bodySmall,
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .padding(bottom = 4.dp),
                                        )
                                    } ?: Text(
                                        text = if (uiState.isSelectionMode) "周辺駅なし" else "現在地未取得",
                                        style = MaterialTheme.typography.bodySmall,
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(bottom = 4.dp),
                                    )
                                }
                                NearbyStationList(
                                    stations = uiState.nearbyStations,
                                    onClickStation = { onSelectStation(it.station) },
                                    modifier = Modifier.fillMaxSize(),
                                )
                            }
                        }
                    }
                }
            }

            // Error banners (refresh failure / map style failure with retry)
            if (uiState.errorMessage != null || uiState.mapStyleError != null) {
                Column(
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    uiState.mapStyleError?.let { msg ->
                        Surface(
                            shape = RoundedCornerShape(12.dp),
                            color = MaterialTheme.colorScheme.errorContainer,
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween,
                            ) {
                                Text(msg, style = MaterialTheme.typography.bodySmall, modifier = Modifier.weight(1f))
                                TextButton(onClick = onRetryMapStyle) { Text("再試行") }
                                TextButton(onClick = onDismissStyleError) { Text("閉じる") }
                            }
                        }
                    }
                    uiState.errorMessage?.let { msg ->
                        Surface(
                            shape = RoundedCornerShape(12.dp),
                            color = MaterialTheme.colorScheme.errorContainer,
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween,
                            ) {
                                Text(msg, style = MaterialTheme.typography.bodySmall, modifier = Modifier.weight(1f))
                                TextButton(onClick = onDismissError) { Text("閉じる") }
                            }
                        }
                    }
                }
            }
        }
    }

    pendingAccessRemoval?.let { station ->
        AlertDialog(
            onDismissRequest = { pendingAccessRemoval = null },
            title = { Text("アクセス記録の解除") },
            text = { Text("${station.name} のアクセス記録を解除しますか？回数や履歴は失われます。") },
            confirmButton = {
                TextButton(onClick = {
                    pendingAccessRemoval = null
                    onToggleManualAccess(station)
                }) { Text("解除する") }
            },
            dismissButton = {
                TextButton(onClick = { pendingAccessRemoval = null }) { Text("キャンセル") }
            },
        )
    }

    if (showFullscreenMenu) {
        ModalBottomSheet(onDismissRequest = { showFullscreenMenu = false }) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 20.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Text("メニュー", style = MaterialTheme.typography.titleMedium)
                // Auto fullscreen (multi-window) has no bottom-cluster exit
                // button, so exiting is the very first menu item. Manual
                // fullscreen keeps it in the last group instead; its exit
                // button sits in the bottom cluster as usual.
                if (isAutoOnlyFullscreen) {
                    MenuChipGroup(
                        title = "解除",
                        chips = listOf<Pair<String, () -> Unit>>(
                            "フルスクリーンを解除" to {
                                showFullscreenMenu = false
                                onExitFullscreen()
                            },
                        ),
                    )
                    HorizontalDivider()
                }
                MenuChipGroup(
                    title = "タブ",
                    chips = listOf<Pair<String, () -> Unit>>(
                        "探索" to { showFullscreenMenu = false },
                        "記録" to {
                            showFullscreenMenu = false
                            onNavigateTab("records")
                        },
                        "設定" to {
                            showFullscreenMenu = false
                            onNavigateTab("settings")
                        },
                    ),
                )
                MenuChipGroup(
                    title = "機能",
                    chips = listOf<Pair<String, () -> Unit>>(
                        "駅検索" to {
                            showFullscreenMenu = false
                            showSearchSheet = true
                        },
                        "地図レイヤー" to {
                            showFullscreenMenu = false
                            showLayersSheet = true
                        },
                    ),
                )
                MenuChipGroup(
                    title = "測位",
                    chips = when (uiState.tracking.trackingState) {
                        TrackingState.Stopped -> listOf<Pair<String, () -> Unit>>(
                            "測位を開始" to {
                                showFullscreenMenu = false
                                onStart()
                            },
                        )
                        TrackingState.Running -> listOf<Pair<String, () -> Unit>>(
                            "一時停止" to {
                                showFullscreenMenu = false
                                onPause()
                            },
                            "測位を終了" to {
                                showFullscreenMenu = false
                                onStop()
                            },
                        )
                        TrackingState.Paused -> listOf<Pair<String, () -> Unit>>(
                            "測位を再開" to {
                                showFullscreenMenu = false
                                onResume()
                            },
                            "測位を終了" to {
                                showFullscreenMenu = false
                                onStop()
                            },
                        )
                    },
                )
                if (!isAutoOnlyFullscreen) {
                    MenuChipGroup(
                        title = "解除",
                        chips = listOf<Pair<String, () -> Unit>>(
                            "フルスクリーンを解除" to {
                                showFullscreenMenu = false
                                onExitFullscreen()
                            },
                        ),
                    )
                }
                Box(modifier = Modifier.height(16.dp))
            }
        }
    }

    if (showLayersSheet) {
        ModalBottomSheet(onDismissRequest = { showLayersSheet = false }) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 20.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Text("地図レイヤー・表示設定", style = MaterialTheme.typography.titleMedium)
                LayerToggleRow("鉄道路線", uiState.settings.showLinePolylines) { onToggleLines() }
                LayerToggleRow("ボロノイ図（境界）", uiState.settings.showVoronoi) { onToggleVoronoi() }
                LayerToggleRow("距離サークル（同心円）", uiState.settings.showRadarCircles) { onToggleDistanceCircles() }
                LayerToggleRow("ズームボタン", uiState.settings.zoomButtonsVisible) {
                    onSetZoomButtonsVisible(!uiState.settings.zoomButtonsVisible)
                }

                HorizontalDivider()
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { showPinColorModeSheet = true }
                        .padding(vertical = 6.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("駅アイコンの色", style = MaterialTheme.typography.bodyMedium)
                        Text(
                            text = when (uiState.settings.stationPinColorMode) {
                                StationPinColorMode.EKIMEMO_ATTR ->
                                    if (uiState.attributeColorFallbackActive) {
                                        "駅メモ属性（データ未取得のためアクセス状態で表示中）"
                                    } else {
                                        "駅メモ属性"
                                    }
                                StationPinColorMode.ACCESS_STATE -> "アクセス状態"
                            },
                            style = MaterialTheme.typography.bodySmall,
                        )
                    }
                    Text("変更", style = MaterialTheme.typography.labelLarge)
                }
                LayerToggleRow(
                    "アクセス済みエリア塗り",
                    uiState.settings.voronoiAccessedFillEnabled,
                ) {
                    onSetAccessedFillEnabled(!uiState.settings.voronoiAccessedFillEnabled)
                }
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { showFillColorSheet = true }
                        .padding(vertical = 6.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Box(
                            modifier = Modifier
                                .size(28.dp)
                                .clip(RoundedCornerShape(8.dp))
                                .background(
                                    runCatching {
                                        Color(android.graphics.Color.parseColor(uiState.settings.voronoiAccessedFillColorHex))
                                    }.getOrDefault(Color(0xFF43A047)).copy(
                                        alpha = uiState.settings.voronoiAccessedFillOpacity.coerceIn(0f, 1f),
                                    ),
                                ),
                        )
                        Column {
                            Text("塗りの色", style = MaterialTheme.typography.bodyMedium)
                            Text(
                                "${uiState.settings.voronoiAccessedFillColorHex} / " +
                                    "不透明度 ${(uiState.settings.voronoiAccessedFillOpacity * 100).roundToInt()}%",
                                style = MaterialTheme.typography.bodySmall,
                            )
                        }
                    }
                    Text("変更", style = MaterialTheme.typography.labelLarge)
                }

                if (uiState.availableEngines.size > 1) {
                    HorizontalDivider()
                    Text("地図エンジン", style = MaterialTheme.typography.labelLarge)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        uiState.availableEngines.forEach { engine ->
                            FilterChip(
                                selected = uiState.settings.mapEngine == engine,
                                onClick = { onSetMapEngine(engine) },
                                label = { Text(if (engine == MapEngine.MAPLIBRE) "MapLibre" else "Google Maps") },
                            )
                        }
                    }
                }

                if (uiState.accessedStationIds.isNotEmpty()) {
                    LayerToggleRow("削除済み過去アクセス駅", uiState.settings.showArchivedAccessedStations) {
                        onToggleShowArchived()
                    }
                }
                if (uiState.settings.includeExtraDataset && uiState.extraStationCount > 0) {
                    LayerToggleRow("駅メモ未登録の廃駅・廃線", uiState.settings.showExtraClosedStations) {
                        onToggleShowExtraClosed()
                    }
                }

                HorizontalDivider()
                MenuRow(if (isFullscreen) "フルスクリーンを解除" else "フルスクリーン表示") {
                    showLayersSheet = false
                    if (isFullscreen) onExitFullscreen() else onEnterFullscreen()
                }
                Box(modifier = Modifier.height(16.dp))
            }
        }
    }

    if (showPinColorModeSheet) {
        StationPinColorModeSheet(
            currentMode = uiState.settings.stationPinColorMode,
            outlineEnabled = uiState.settings.stationPinAttrAccessOutlineEnabled,
            attributeDataAvailable = uiState.attributeDataAvailable,
            onSelectMode = { mode -> onSetPinColorMode(mode) },
            onOutlineEnabledChange = onSetPinAttrOutlineEnabled,
            onDismiss = { showPinColorModeSheet = false },
        )
    }

    if (showFillColorSheet) {
        AccessedFillColorSheet(
            initialColorHex = uiState.settings.voronoiAccessedFillColorHex,
            initialOpacity = uiState.settings.voronoiAccessedFillOpacity,
            onColorChange = { hex ->
                onSetAccessedFillColor(hex, uiState.settings.voronoiAccessedFillOpacity)
            },
            onOpacityChange = { opacity ->
                onSetAccessedFillColor(uiState.settings.voronoiAccessedFillColorHex, opacity)
            },
            onDismiss = { showFillColorSheet = false },
        )
    }

    if (showSearchSheet) {
        ModalBottomSheet(onDismissRequest = { showSearchSheet = false }) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 240.dp, max = 520.dp)
                    .padding(horizontal = 16.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text("駅検索（端末内オフライン）", style = MaterialTheme.typography.titleMedium)
                var searchText by rememberSaveable { mutableStateOf(uiState.searchQuery) }
                OutlinedTextField(
                    value = searchText,
                    onValueChange = { value ->
                        searchText = value
                        onSearchQueryChanged(value)
                    },
                    label = { Text("駅名・かな・路線名（正式名含む）") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                LazyColumn(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    items(uiState.searchResults, key = { it.station.stationId }) { res ->
                        val st = res.station
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable {
                                    onSelectStation(st)
                                    showSearchSheet = false
                                }
                                .padding(vertical = 10.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = if (st.isEkimemoActive) st.name else "${st.name}（拡張廃駅）",
                                    style = MaterialTheme.typography.bodyMedium,
                                )
                                Text(st.primaryLineName, style = MaterialTheme.typography.bodySmall)
                            }
                            res.distanceMeters?.let { d ->
                                Text(TrackingNotifications.formatDistance(d), style = MaterialTheme.typography.labelSmall)
                            }
                        }
                        HorizontalDivider()
                    }
                }
            }
        }
    }
}

@Composable
private fun MenuRow(label: String, onClick: () -> Unit) {
    Text(
        text = label,
        style = MaterialTheme.typography.bodyLarge,
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(vertical = 12.dp),
    )
}

/** One menu group: a small heading plus its actions as wrapping chips. */
@OptIn(ExperimentalLayoutApi::class, ExperimentalMaterial3Api::class)
@Composable
private fun MenuChipGroup(title: String, chips: List<Pair<String, () -> Unit>>) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(title, style = MaterialTheme.typography.labelLarge)
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            chips.forEach { (label, onClick) ->
                AssistChip(onClick = onClick, label = { Text(label) })
            }
        }
    }
}

@Composable
private fun SmallPill(text: String) {
    Surface(
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.surface.copy(alpha = 0.9f),
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.labelSmall,
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
        )
    }
}

@Composable
private fun OneShotChip(uiState: HomeUiState, onDismiss: () -> Unit) {
    val fix = uiState.oneShotFix
    val error = uiState.oneShotError
    when {
        error != null -> Surface(
            shape = RoundedCornerShape(12.dp),
            color = MaterialTheme.colorScheme.errorContainer,
        ) {
            Row(
                modifier = Modifier.padding(start = 10.dp, end = 4.dp, top = 2.dp, bottom = 2.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(error, style = MaterialTheme.typography.labelSmall, modifier = Modifier.weight(1f, fill = false))
                IconButton(onClick = onDismiss, modifier = Modifier.size(36.dp)) {
                    Icon(
                        painter = painterResource(R.drawable.ic_home_close),
                        contentDescription = "閉じる",
                        modifier = Modifier.size(18.dp),
                    )
                }
            }
        }
        fix != null -> {
            val timeText = remember(fix.timeMs) {
                SimpleDateFormat("HH:mm:ss", Locale.JAPAN).format(Date(fix.timeMs))
            }
            val stale = uiState.oneShotStaleAgeMinutes
            val label = if (stale != null) {
                "約${stale}分前の位置 / 精度 ±${fix.accuracyMeters.roundToInt()}m"
            } else {
                "現在地 精度 ±${fix.accuracyMeters.roundToInt()}m / $timeText 取得"
            }
            Surface(
                shape = RoundedCornerShape(12.dp),
                color = MaterialTheme.colorScheme.surface.copy(alpha = 0.94f),
                tonalElevation = 3.dp,
            ) {
                Row(
                    modifier = Modifier.padding(start = 10.dp, end = 4.dp, top = 2.dp, bottom = 2.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(label, style = MaterialTheme.typography.labelSmall)
                    IconButton(onClick = onDismiss, modifier = Modifier.size(36.dp)) {
                        Icon(
                            painter = painterResource(R.drawable.ic_home_close),
                            contentDescription = "現在地表示を閉じる",
                            modifier = Modifier.size(18.dp),
                        )
                    }
                }
            }
        }
    }
}

/** Height of the thin fullscreen status bar; control top padding follows it. */
private const val FULLSCREEN_BAR_HEIGHT_DP = 42

/**
 * Thin one-row bar kept at the top in fullscreen (auto and manual):
 * state dot + nearest station / distance / line on a single line, plus
 * small pause/resume and stop buttons. Search is omitted here; it stays
 * reachable from the menu sheet.
 */
@Composable
private fun FullscreenStatusBar(
    uiState: HomeUiState,
    onStart: () -> Unit,
    onPause: () -> Unit,
    onResume: () -> Unit,
    onStop: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.surface.copy(alpha = 0.96f),
        tonalElevation = 4.dp,
        shadowElevation = 4.dp,
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(FULLSCREEN_BAR_HEIGHT_DP.dp)
                .padding(horizontal = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            val nearest = uiState.tracking.nearestStation
            val state = uiState.tracking.trackingState
            Box(
                modifier = Modifier
                    .size(10.dp)
                    .clip(CircleShape)
                    .background(
                        when (state) {
                            TrackingState.Running -> Color(0xFF2E7D32)
                            TrackingState.Paused -> Color(0xFFEF6C00)
                            TrackingState.Stopped -> MaterialTheme.colorScheme.outline
                        },
                    )
                    .semantics {
                        contentDescription = when (state) {
                            TrackingState.Running -> "測位中"
                            TrackingState.Paused -> "一時停止中"
                            TrackingState.Stopped -> "停止中"
                        }
                    },
            )
            Text(
                text = when {
                    nearest != null ->
                        "${nearest.station.name} / " +
                            "${TrackingNotifications.formatDistance(nearest.distanceMeters)}" +
                            " ・ ${nearest.station.primaryLineName}"
                    state == TrackingState.Stopped -> "停止中"
                    state == TrackingState.Paused -> "一時停止中"
                    else -> "測位中 ・ 最寄り駅を探索中"
                },
                style = MaterialTheme.typography.titleSmall,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f).padding(start = 6.dp),
            )
            when (state) {
                TrackingState.Stopped -> IconButton(
                    onClick = onStart,
                    modifier = Modifier.size(36.dp),
                ) {
                    Icon(
                        painter = painterResource(R.drawable.ic_home_play),
                        contentDescription = "測位を開始",
                        modifier = Modifier.size(20.dp),
                    )
                }
                TrackingState.Running -> {
                    IconButton(onClick = onPause, modifier = Modifier.size(36.dp)) {
                        Icon(
                            painter = painterResource(R.drawable.ic_home_pause),
                            contentDescription = "一時停止",
                            modifier = Modifier.size(20.dp),
                        )
                    }
                    IconButton(onClick = onStop, modifier = Modifier.size(36.dp)) {
                        Icon(
                            painter = painterResource(R.drawable.ic_home_stop),
                            contentDescription = "測位を終了",
                            modifier = Modifier.size(20.dp),
                        )
                    }
                }
                TrackingState.Paused -> {
                    IconButton(onClick = onResume, modifier = Modifier.size(36.dp)) {
                        Icon(
                            painter = painterResource(R.drawable.ic_home_play),
                            contentDescription = "測位を再開",
                            modifier = Modifier.size(20.dp),
                        )
                    }
                    IconButton(onClick = onStop, modifier = Modifier.size(36.dp)) {
                        Icon(
                            painter = painterResource(R.drawable.ic_home_stop),
                            contentDescription = "測位を終了",
                            modifier = Modifier.size(20.dp),
                        )
                    }
                }
            }
        }
    }
}

/** One-row status card: state dot + two-line text + icon actions (start keeps its pill). */
@Composable
private fun CompactStatusBar(
    uiState: HomeUiState,
    onStart: () -> Unit,
    onPause: () -> Unit,
    onResume: () -> Unit,
    onStop: () -> Unit,
    onOpenSearch: () -> Unit,
) {
    Surface(
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surface.copy(alpha = 0.96f),
        tonalElevation = 4.dp,
        shadowElevation = 4.dp,
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 56.dp)
                .padding(horizontal = 12.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            val nearest = uiState.tracking.nearestStation
            val state = uiState.tracking.trackingState
            Box(
                modifier = Modifier
                    .size(10.dp)
                    .clip(CircleShape)
                    .background(
                        when (state) {
                            TrackingState.Running -> Color(0xFF2E7D32)
                            TrackingState.Paused -> Color(0xFFEF6C00)
                            TrackingState.Stopped -> MaterialTheme.colorScheme.outline
                        },
                    )
                    .semantics {
                        contentDescription = when (state) {
                            TrackingState.Running -> "測位中"
                            TrackingState.Paused -> "一時停止中"
                            TrackingState.Stopped -> "停止中"
                        }
                    },
            )
            Column(modifier = Modifier.weight(1f).padding(start = 6.dp)) {
                Text(
                    text = when {
                        nearest != null ->
                            "${nearest.station.name} / ${TrackingNotifications.formatDistance(nearest.distanceMeters)}"
                        state == TrackingState.Stopped -> "停止中"
                        state == TrackingState.Paused -> "一時停止中"
                        else -> "測位中"
                    },
                    style = MaterialTheme.typography.titleSmall,
                    maxLines = 1,
                )
                Text(
                    text = when {
                        nearest != null -> {
                            val label = if (state == TrackingState.Paused) "一時停止" else "測位中"
                            "$label ・ ${nearest.station.primaryLineName}"
                        }
                        state == TrackingState.Stopped -> "開始して測位"
                        state == TrackingState.Paused -> "再開して測位"
                        else -> "最寄り駅を探索中"
                    },
                    style = MaterialTheme.typography.labelSmall,
                    maxLines = 1,
                )
            }
            IconButton(onClick = onOpenSearch, modifier = Modifier.size(44.dp)) {
                Icon(
                    painter = painterResource(R.drawable.ic_home_search),
                    contentDescription = "駅検索",
                )
            }
            when (state) {
                TrackingState.Stopped -> Button(onClick = onStart) {
                    Icon(
                        painter = painterResource(R.drawable.ic_home_play),
                        contentDescription = null,
                        modifier = Modifier.size(18.dp),
                    )
                    Text("開始", modifier = Modifier.padding(start = 4.dp))
                }
                TrackingState.Running -> {
                    IconButton(onClick = onPause, modifier = Modifier.size(44.dp)) {
                        Icon(
                            painter = painterResource(R.drawable.ic_home_pause),
                            contentDescription = "一時停止",
                        )
                    }
                    IconButton(onClick = onStop, modifier = Modifier.size(44.dp)) {
                        Icon(
                            painter = painterResource(R.drawable.ic_home_stop),
                            contentDescription = "測位を終了",
                        )
                    }
                }
                TrackingState.Paused -> {
                    IconButton(onClick = onResume, modifier = Modifier.size(44.dp)) {
                        Icon(
                            painter = painterResource(R.drawable.ic_home_play),
                            contentDescription = "測位を再開",
                        )
                    }
                    IconButton(onClick = onStop, modifier = Modifier.size(44.dp)) {
                        Icon(
                            painter = painterResource(R.drawable.ic_home_stop),
                            contentDescription = "測位を終了",
                        )
                    }
                }
            }
        }
    }
}

/**
 * Google Maps-style control clusters. Top cluster: (menu in fullscreen),
 * layers, compass when rotated, clear-track. Bottom-end, top to bottom:
 * zoom in, zoom out, my location, fullscreen enter (or, in manual
 * fullscreen, exit in the same spot; auto fullscreen has no exit button
 * here). [layout] decides top-start vs top-end and bottom visibility
 * from the collision prediction; [bottomOffsetPx] is read in the layout
 * phase so the cluster follows the drawer without recomposing.
 */
@Composable
private fun MapControls(
    uiState: HomeUiState,
    isFullscreen: Boolean,
    isManualFullscreen: Boolean,
    layout: MapControlLayoutDecision,
    onResetNorth: () -> Unit,
    onOpenLayers: () -> Unit,
    onOpenMenu: () -> Unit,
    onMyLocation: () -> Unit,
    onClearTrack: () -> Unit,
    onZoomBy: (Double) -> Unit,
    onEnterFullscreen: () -> Unit,
    onExitFullscreen: () -> Unit,
    bottomOffsetPx: () -> Float,
    topPaddingDp: Int,
) {
    val density = LocalDensity.current
    Box(
        modifier = Modifier
            .fillMaxSize()
            .statusBarsPadding()
            .padding(start = 12.dp, end = 12.dp, top = topPaddingDp.dp, bottom = 12.dp),
    ) {
        Column(
            modifier = Modifier.align(
                if (layout.topClusterAtStart) Alignment.TopStart else Alignment.TopEnd,
            ),
            verticalArrangement = Arrangement.spacedBy(8.dp),
            horizontalAlignment = if (layout.topClusterAtStart) {
                Alignment.Start
            } else {
                Alignment.End
            },
        ) {
            if (isFullscreen) {
                MapControlButton(
                    iconRes = R.drawable.ic_home_menu,
                    contentDescription = "メニュー",
                    onClick = onOpenMenu,
                )
            }
            MapControlButton(
                iconRes = R.drawable.ic_home_layers,
                contentDescription = "地図レイヤー",
                onClick = onOpenLayers,
            )
            val bearing = uiState.camera.bearing
            if (MapCameraLogic.bearingDifference(bearing, 0.0) > 1.0) {
                MapControlButton(
                    iconRes = R.drawable.ic_home_compass,
                    contentDescription = "北向きに戻す",
                    onClick = onResetNorth,
                    iconModifier = Modifier.graphicsLayer { rotationZ = -bearing.toFloat() },
                )
            }
            if (uiState.showingTrackPoints) {
                MapControlButton(
                    iconRes = R.drawable.ic_home_close,
                    contentDescription = "移動記録の表示を消す",
                    onClick = onClearTrack,
                )
            }
        }

        if (layout.showBottomCluster) Column(
            modifier = Modifier
                .align(Alignment.BottomEnd)
                .offset {
                    IntOffset(
                        0,
                        -(bottomOffsetPx() + with(density) { 8.dp.toPx() }).roundToInt(),
                    )
                },
            verticalArrangement = Arrangement.spacedBy(8.dp),
            horizontalAlignment = Alignment.End,
        ) {
            if (uiState.settings.zoomButtonsVisible) {
                MapControlButton(
                    iconRes = R.drawable.ic_home_add,
                    contentDescription = "拡大",
                    onClick = { onZoomBy(HomeMapLogic.ZOOM_STEP) },
                )
                MapControlButton(
                    iconRes = R.drawable.ic_home_remove,
                    contentDescription = "縮小",
                    onClick = { onZoomBy(-HomeMapLogic.ZOOM_STEP) },
                )
            }
            SmallFloatingActionButton(
                onClick = onMyLocation,
                modifier = Modifier.size(48.dp),
                elevation = FloatingActionButtonDefaults.elevation(4.dp),
            ) {
                if (uiState.oneShotInProgress) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(22.dp),
                        strokeWidth = 2.5.dp,
                    )
                } else {
                    Icon(
                        painter = painterResource(R.drawable.ic_home_my_location),
                        contentDescription = "現在地",
                    )
                }
            }
            when {
                !isFullscreen -> MapControlButton(
                    iconRes = R.drawable.ic_home_fullscreen,
                    contentDescription = "フルスクリーン表示",
                    onClick = onEnterFullscreen,
                )
                // Manual fullscreen exits from the usual bottom-end spot.
                // Auto fullscreen deliberately has no button here; its
                // exit is the first item of the menu sheet.
                isManualFullscreen -> MapControlButton(
                    iconRes = R.drawable.ic_home_fullscreen_exit,
                    contentDescription = "フルスクリーンを解除",
                    onClick = onExitFullscreen,
                )
            }
        }
    }
}

@Composable
private fun MapControlButton(
    iconRes: Int,
    contentDescription: String,
    onClick: () -> Unit,
    iconModifier: Modifier = Modifier,
) {
    SmallFloatingActionButton(
        onClick = onClick,
        modifier = Modifier.size(48.dp),
        elevation = FloatingActionButtonDefaults.elevation(4.dp),
    ) {
        Icon(
            painter = painterResource(iconRes),
            contentDescription = contentDescription,
            modifier = iconModifier,
        )
    }
}

@Composable
private fun StationCalloutCard(
    uiState: HomeUiState,
    station: Station,
    candidates: List<Station>,
    distanceFromGpsMeters: Double?,
    isAccessed: Boolean,
    isTarget: Boolean,
    onSelectCandidate: (Station) -> Unit,
    onToggleAccess: () -> Unit,
    onToggleTarget: () -> Unit,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(16.dp),
        tonalElevation = 8.dp,
        shadowElevation = 8.dp,
    ) {
        Column(
            modifier = Modifier.padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    val extraLines = (station.lineCount - 1).coerceAtLeast(0)
                    val lineLabel = if (extraLines > 0) "${station.primaryLineName} ほか${extraLines}路線" else station.primaryLineName
                    Text(station.name, style = MaterialTheme.typography.titleMedium)
                    Text(lineLabel, style = MaterialTheme.typography.bodySmall)
                }
                IconButton(onClick = onClose, modifier = Modifier.size(44.dp)) {
                    Icon(
                        painter = painterResource(R.drawable.ic_home_close),
                        contentDescription = "選択を閉じる",
                    )
                }
            }
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                val distText = distanceFromGpsMeters?.let { "現在地から ${TrackingNotifications.formatDistance(it)}" } ?: "現在地未取得"
                val accessText = if (isAccessed) "アクセス済" else "未アクセス"
                Text("$distText ・ $accessText", style = MaterialTheme.typography.bodySmall)
                if (uiState.settings.stationPinColorMode == StationPinColorMode.EKIMEMO_ATTR) {
                    AttributeChip(attr = station.ekimemoAttr)
                }
            }

            if (candidates.size > 1) {
                LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    items(candidates, key = { it.stationId }) { cand ->
                        FilterChip(
                            selected = cand.stationId == station.stationId,
                            onClick = { onSelectCandidate(cand) },
                            label = { Text(cand.name) },
                        )
                    }
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = onToggleAccess) { Text(if (isAccessed) "記録解除" else "手動記録") }
                OutlinedButton(onClick = onToggleTarget) { Text(if (isTarget) "指定解除" else "指定駅登録") }
            }
        }
    }
}

/** Attribute chip so colour is never the only carrier of the attribute fact. */
@Composable
private fun AttributeChip(attr: EkimemoAttr?) {
    val (label, color) = when (attr) {
        EkimemoAttr.ECO -> "eco" to Color(0xFF43A047)
        EkimemoAttr.HEAT -> "heat" to Color(0xFFE53935)
        EkimemoAttr.COOL -> "cool" to Color(0xFF1E88E5)
        EkimemoAttr.UNKNOWN -> "属性 unknown" to Color(0xFF757575)
        null -> "属性未取得" to Color(0xFF757575)
    }
    Surface(shape = RoundedCornerShape(10.dp), color = color.copy(alpha = 0.16f)) {
        Row(
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(5.dp),
        ) {
            Box(
                modifier = Modifier
                    .size(9.dp)
                    .clip(CircleShape)
                    .background(color),
            )
            Text(label, style = MaterialTheme.typography.labelSmall)
        }
    }
}

@Composable
private fun NearbySheetHeader(
    uiState: HomeUiState,
    onReturnToCurrentLocation: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 2.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        val selected = uiState.selectedStation
        Text(
            text = if (selected != null) {
                "選択駅：${selected.name} 周辺を表示中"
            } else {
                "周辺駅（${uiState.nearbyStations.size}件）"
            },
            style = MaterialTheme.typography.titleSmall,
            modifier = Modifier.weight(1f),
        )
        if (selected != null) {
            TextButton(onClick = onReturnToCurrentLocation) { Text("現在地へ戻る") }
        }
    }
}

@Composable
private fun LayerToggleRow(label: String, checked: Boolean, onToggle: () -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(label, style = MaterialTheme.typography.bodyMedium)
        Switch(checked = checked, onCheckedChange = { onToggle() })
    }
}

@Composable
private fun NearbyStationList(
    stations: List<NearbyStation>,
    onClickStation: (NearbyStation) -> Unit,
    modifier: Modifier = Modifier,
) {
    LazyColumn(
        modifier = modifier,
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        items(stations, key = { it.station.stationId }) { item ->
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { onClickStation(item) }
                    .padding(vertical = 6.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(item.station.name, style = MaterialTheme.typography.bodyMedium)
                    Text(item.station.primaryLineName, style = MaterialTheme.typography.bodySmall)
                }
                Text(TrackingNotifications.formatDistance(item.distanceMeters))
            }
            HorizontalDivider()
        }
    }
}

@Preview(showBackground = true)
@Composable
private fun HomeScreenPreview() {
    val sampleStation = Station("1", "1110101", null, "函館", "はこだて", "函館 はこだて", 41.7737, 140.7264, 1, true, false, "1", "JR函館本線", 2)
    MaterialTheme {
        HomeScreenContent(
            uiState = HomeUiState(
                nearbyStations = listOf(NearbyStation(sampleStation, 120.0)),
            ),
            mapContent = { mod -> Surface(modifier = mod, tonalElevation = 1.dp) {} },
            onStart = {}, onPause = {}, onResume = {}, onStop = {},
            onToggleLines = {}, onToggleVoronoi = {}, onToggleDistanceCircles = {},
            onSetMapEngine = {}, onToggleShowArchived = {}, onToggleShowExtraClosed = {},
            onMyLocationClicked = {}, onResetNorth = {}, onClearTrack = {},
            onSelectStation = {}, onClearSelection = {}, onToggleManualAccess = {}, onToggleTarget = {},
            onSearchQueryChanged = {},
        )
    }
}

/**
 * Nested-scroll bridge between the nearby-station list and the drawer.
 * Foundation 1.12 has no public AnchoredDraggableNestedScrollConnection,
 * so this forwards scroll/fling deltas to the drawer's
 * [AnchoredDraggableState.dispatchRawDelta] / settle, mirroring the
 * behaviour of the internal connection: scrolling up expands the drawer
 * before the list scrolls, scrolling down at the top of the list
 * collapses it. Drawer offset grows downwards (0 = expanded).
 */
private class DrawerNestedScrollConnection(
    private val state: AnchoredDraggableState<BottomSheetStage>,
) : NestedScrollConnection {
    override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset {
        val delta = available.y
        return if (delta < 0f) {
            Offset(0f, state.dispatchRawDelta(delta))
        } else {
            Offset.Zero
        }
    }

    override fun onPostScroll(
        consumed: Offset,
        available: Offset,
        source: NestedScrollSource,
    ): Offset = Offset(0f, state.dispatchRawDelta(available.y))

    override suspend fun onPreFling(available: Velocity): Velocity {
        val offset = state.offset
        return if (available.y < 0f && offset.isFinite() && offset > state.anchors.minPosition()) {
            state.settle(available.y)
            available
        } else {
            Velocity.Zero
        }
    }

    override suspend fun onPostFling(consumed: Velocity, available: Velocity): Velocity {
        state.settle(available.y)
        return available
    }
}
