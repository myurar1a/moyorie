package io.github.myurar1a.moyorie.feature.home

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FloatingActionButtonDefaults
import androidx.compose.material3.HorizontalDivider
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
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import io.github.myurar1a.moyorie.core.map.MapCallbacks
import io.github.myurar1a.moyorie.core.map.MapCameraState
import io.github.myurar1a.moyorie.core.map.MapClusterSelection
import io.github.myurar1a.moyorie.core.map.MapRenderer
import io.github.myurar1a.moyorie.core.model.BoundingBox
import io.github.myurar1a.moyorie.core.model.MapEngine
import io.github.myurar1a.moyorie.core.model.NearbyStation
import io.github.myurar1a.moyorie.core.model.Station
import io.github.myurar1a.moyorie.core.model.TrackingState
import io.github.myurar1a.moyorie.feature.tracking.TrackingNotifications
import kotlin.math.abs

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
        modifier = modifier,
    )
}

@OptIn(ExperimentalMaterial3Api::class)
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
    modifier: Modifier = Modifier,
) {
    var sheetStage by rememberSaveable { mutableStateOf(BottomSheetStage.COLLAPSED) }
    var showLayersSheet by rememberSaveable { mutableStateOf(false) }
    var showSearchSheet by rememberSaveable { mutableStateOf(false) }
    // Station whose access record is pending removal confirmation.
    var pendingAccessRemoval by remember { mutableStateOf<Station?>(null) }
    val requestToggleAccess: (Station) -> Unit = { station ->
        if (station.stationId in uiState.accessedStationIds) {
            pendingAccessRemoval = station
        } else {
            onToggleManualAccess(station)
        }
    }

    Surface(
        modifier = modifier.fillMaxSize(),
        color = MaterialTheme.colorScheme.background,
    ) {
        BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
            val outerMaxHeight = maxHeight
            val isWideLandscape = maxWidth >= 720.dp && maxWidth > maxHeight
            val isBubbleCompact = maxHeight < 520.dp

            if (isWideLandscape) {
                Row(modifier = Modifier.fillMaxSize()) {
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
                            uiState.selectedStation?.let { selected ->
                                StationCalloutCard(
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
                    Box(modifier = Modifier.weight(1f).fillMaxHeight()) {
                        mapContent(Modifier.fillMaxSize())
                        MapSideControls(
                            camera = uiState.camera,
                            hasTrackOverlay = uiState.showingTrackPoints,
                            onResetNorth = onResetNorth,
                            onOpenLayers = { showLayersSheet = true },
                            onMyLocation = onMyLocationClicked,
                            onClearTrack = onClearTrack,
                            modifier = Modifier
                                .fillMaxSize()
                                .statusBarsPadding()
                                .padding(12.dp),
                        )
                    }
                }
            } else {
                Box(modifier = Modifier.fillMaxSize()) {
                    mapContent(Modifier.fillMaxSize())

                    // Top compact status bar (Edge-to-Edge safe with statusBarsPadding)
                    Column(
                        modifier = Modifier
                            .align(Alignment.TopCenter)
                            .fillMaxWidth()
                            .statusBarsPadding()
                            .padding(horizontal = 12.dp, vertical = 8.dp),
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
                        if (uiState.voronoiSuppressedReason != null) {
                            Surface(
                                shape = RoundedCornerShape(12.dp),
                                color = MaterialTheme.colorScheme.surface.copy(alpha = 0.9f),
                            ) {
                                Text(
                                    text = "※広域表示のためボロノイ図を一時抑止中",
                                    style = MaterialTheme.typography.labelSmall,
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                                )
                            }
                        }
                    }

                    // Google Maps-style floating controls (Compass, Layers, My Location)
                    val collapsedPeek = if (isBubbleCompact) 60.dp else 92.dp
                    val maxSheetHeight = when (sheetStage) {
                        BottomSheetStage.COLLAPSED -> collapsedPeek
                        BottomSheetStage.HALF -> outerMaxHeight * 0.42f
                        BottomSheetStage.EXPANDED -> outerMaxHeight * 0.72f
                    }
                    MapSideControls(
                        camera = uiState.camera,
                        hasTrackOverlay = uiState.showingTrackPoints,
                        onResetNorth = onResetNorth,
                        onOpenLayers = { showLayersSheet = true },
                        onMyLocation = onMyLocationClicked,
                        onClearTrack = onClearTrack,
                        modifier = Modifier
                            .fillMaxSize()
                            .statusBarsPadding()
                            .padding(
                                start = 12.dp,
                                end = 12.dp,
                                top = 112.dp,
                                bottom = maxSheetHeight + 12.dp,
                            ),
                    )

                    // Station callout popup above bottom sheet in Selection Mode
                    uiState.selectedStation?.let { selected ->
                        StationCalloutCard(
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
                                .padding(bottom = maxSheetHeight + 8.dp),
                        )
                    }

                    // Swipeable 3-stage bottom sheet
                    var dragAccum by remember { mutableFloatStateOf(0f) }
                    Surface(
                        modifier = Modifier
                            .align(Alignment.BottomCenter)
                            .fillMaxWidth()
                            .heightIn(min = 56.dp, max = maxSheetHeight),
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
                                .fillMaxWidth()
                                .padding(horizontal = 16.dp, vertical = 6.dp),
                        ) {
                            // Drag handle + swipe gesture across 3 stages
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .pointerInput(sheetStage) {
                                        detectVerticalDragGestures(
                                            onDragStart = { dragAccum = 0f },
                                            onVerticalDrag = { _, dragAmount -> dragAccum += dragAmount },
                                            onDragEnd = {
                                                sheetStage = when {
                                                    dragAccum < -40f -> when (sheetStage) {
                                                        BottomSheetStage.COLLAPSED -> BottomSheetStage.HALF
                                                        BottomSheetStage.HALF -> BottomSheetStage.EXPANDED
                                                        BottomSheetStage.EXPANDED -> BottomSheetStage.EXPANDED
                                                    }
                                                    dragAccum > 40f -> when (sheetStage) {
                                                        BottomSheetStage.EXPANDED -> BottomSheetStage.HALF
                                                        BottomSheetStage.HALF -> BottomSheetStage.COLLAPSED
                                                        BottomSheetStage.COLLAPSED -> BottomSheetStage.COLLAPSED
                                                    }
                                                    else -> sheetStage
                                                }
                                                dragAccum = 0f
                                            },
                                        )
                                    }
                                    .clickable {
                                        sheetStage = when (sheetStage) {
                                            BottomSheetStage.COLLAPSED -> BottomSheetStage.HALF
                                            BottomSheetStage.HALF -> BottomSheetStage.EXPANDED
                                            BottomSheetStage.EXPANDED -> BottomSheetStage.COLLAPSED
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
                            }

                            if (sheetStage != BottomSheetStage.COLLAPSED) {
                                NearbyStationList(
                                    stations = uiState.nearbyStations,
                                    onClickStation = { onSelectStation(it.station) },
                                    modifier = Modifier.fillMaxWidth(),
                                )
                            } else {
                                uiState.nearbyStations.firstOrNull()?.let { first ->
                                    Text(
                                        text = "${first.station.name}（${first.station.primaryLineName}） / ${TrackingNotifications.formatDistance(first.distanceMeters)}",
                                        style = MaterialTheme.typography.bodySmall,
                                    )
                                } ?: Text(
                                    text = if (uiState.isSelectionMode) "周辺駅なし" else "現在地未取得（開始して測位）",
                                    style = MaterialTheme.typography.bodySmall,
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

    if (showLayersSheet) {
        ModalBottomSheet(onDismissRequest = { showLayersSheet = false }) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Text("地図レイヤー・表示設定", style = MaterialTheme.typography.titleMedium)
                LayerToggleRow("鉄道路線", uiState.settings.showLinePolylines) { onToggleLines() }
                LayerToggleRow("ボロノイ図", uiState.settings.showVoronoi) { onToggleVoronoi() }
                LayerToggleRow("距離サークル（同心円）", uiState.settings.showRadarCircles) { onToggleDistanceCircles() }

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
                Box(modifier = Modifier.height(16.dp))
            }
        }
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
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                val nearest = uiState.tracking.nearestStation
                val stateLabel = when (uiState.tracking.trackingState) {
                    TrackingState.Stopped -> "停止中"
                    TrackingState.Running -> "測位中"
                    TrackingState.Paused -> "一時停止"
                }
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = nearest?.let {
                            "最寄り: ${it.station.name} / ${TrackingNotifications.formatDistance(it.distanceMeters)}"
                        } ?: "moyorie（$stateLabel）",
                        style = MaterialTheme.typography.titleSmall,
                    )
                    if (nearest != null) {
                        Text(
                            text = "$stateLabel ・ ${nearest.station.primaryLineName}",
                            style = MaterialTheme.typography.labelSmall,
                        )
                    }
                }
                OutlinedButton(onClick = onOpenSearch) {
                    Text("検索")
                }
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                when (uiState.tracking.trackingState) {
                    TrackingState.Stopped -> Button(onClick = onStart) { Text("開始") }
                    TrackingState.Running -> {
                        OutlinedButton(onClick = onPause) { Text("一時停止") }
                        OutlinedButton(onClick = onStop) { Text("終了") }
                    }
                    TrackingState.Paused -> {
                        Button(onClick = onResume) { Text("再開") }
                        OutlinedButton(onClick = onStop) { Text("終了") }
                    }
                }
            }
        }
    }
}

@Composable
private fun MapSideControls(
    camera: MapCameraState,
    hasTrackOverlay: Boolean,
    onResetNorth: () -> Unit,
    onOpenLayers: () -> Unit,
    onMyLocation: () -> Unit,
    onClearTrack: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Box(modifier = modifier) {
        // Top-right: Layers + Compass (shown only when rotated)
        Column(
            modifier = Modifier.align(Alignment.TopEnd),
            verticalArrangement = Arrangement.spacedBy(8.dp),
            horizontalAlignment = Alignment.End,
        ) {
            SmallFloatingActionButton(
                onClick = onOpenLayers,
                elevation = FloatingActionButtonDefaults.elevation(4.dp),
            ) {
                Text("層", style = MaterialTheme.typography.labelLarge)
            }
            if (abs(camera.bearing) > 1.0) {
                SmallFloatingActionButton(
                    onClick = onResetNorth,
                    elevation = FloatingActionButtonDefaults.elevation(4.dp),
                ) {
                    Text("N", style = MaterialTheme.typography.labelLarge)
                }
            }
            if (hasTrackOverlay) {
                SmallFloatingActionButton(
                    onClick = onClearTrack,
                    elevation = FloatingActionButtonDefaults.elevation(4.dp),
                ) {
                    Text("×", style = MaterialTheme.typography.labelLarge)
                }
            }
        }

        // Bottom-right: My Location button
        SmallFloatingActionButton(
            onClick = onMyLocation,
            modifier = Modifier
                .align(Alignment.BottomEnd)
                .size(44.dp),
            elevation = FloatingActionButtonDefaults.elevation(4.dp),
        ) {
            Text("◎", style = MaterialTheme.typography.titleMedium)
        }
    }
}

@Composable
private fun StationCalloutCard(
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
                TextButton(onClick = onClose) { Text("閉じる") }
            }
            val distText = distanceFromGpsMeters?.let { "現在地から ${TrackingNotifications.formatDistance(it)}" } ?: "現在地未取得"
            val accessText = if (isAccessed) "アクセス済" else "未アクセス"
            Text("$distText ・ $accessText", style = MaterialTheme.typography.bodySmall)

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
