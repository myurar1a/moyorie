package io.github.myurar1a.moyorie.feature.home

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import io.github.myurar1a.moyorie.core.map.MapCallbacks
import io.github.myurar1a.moyorie.core.map.MapRenderer
import io.github.myurar1a.moyorie.core.model.NearbyStation
import io.github.myurar1a.moyorie.core.model.Station
import io.github.myurar1a.moyorie.core.model.TrackingState
import io.github.myurar1a.moyorie.feature.tracking.TrackingNotifications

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
    onToggleRadar: () -> Unit,
    onCenterUser: () -> Unit,
    onClearTrack: () -> Unit,
    onCameraMoved: (io.github.myurar1a.moyorie.core.map.MapCameraState) -> Unit,
    onClusterTapped: (io.github.myurar1a.moyorie.core.map.MapClusterSelection) -> Unit,
    onDismissClusterDialog: () -> Unit,
    modifier: Modifier = Modifier,
) {
    HomeScreenContent(
        uiState = uiState,
        mapContent = { mapMod ->
            renderer.Render(
                payload = uiState.mapPayload,
                callbacks = MapCallbacks(
                    onCameraMoved = onCameraMoved,
                    onClusterTapped = onClusterTapped,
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
        onToggleRadar = onToggleRadar,
        onCenterUser = onCenterUser,
        onClearTrack = onClearTrack,
        onDismissClusterDialog = onDismissClusterDialog,
        modifier = modifier,
    )
}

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
    onToggleRadar: () -> Unit,
    onCenterUser: () -> Unit,
    onClearTrack: () -> Unit,
    onDismissClusterDialog: () -> Unit,
    modifier: Modifier = Modifier,
) {
    var sheetStage by remember { mutableStateOf(BottomSheetStage.COLLAPSED) }

    BoxWithConstraints(modifier = modifier.fillMaxSize()) {
        val outerMaxHeight = maxHeight
        val isWideLandscape = maxWidth >= 720.dp && maxWidth > maxHeight
        // App Bubbles narrow height check: minimize bottom sheet peek height to maximize map visibility.
        val isBubbleCompact = maxHeight < 520.dp

        if (isWideLandscape) {
            Row(modifier = Modifier.fillMaxSize()) {
                Surface(
                    modifier = Modifier
                        .width(340.dp)
                        .fillMaxHeight(),
                    tonalElevation = 3.dp,
                ) {
                    Column(
                        modifier = Modifier.padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        StatusCard(
                            uiState = uiState,
                            onStart = onStart,
                            onPause = onPause,
                            onResume = onResume,
                            onStop = onStop,
                            onToggleLines = onToggleLines,
                            onToggleVoronoi = onToggleVoronoi,
                            onToggleRadar = onToggleRadar,
                            onCenterUser = onCenterUser,
                            onClearTrack = onClearTrack,
                        )
                        HorizontalDivider()
                        NearbyStationList(uiState.nearbyStations, Modifier.weight(1f))
                    }
                }
                Box(modifier = Modifier.weight(1f).fillMaxHeight()) {
                    mapContent(Modifier.fillMaxSize())
                }
            }
        } else {
            Box(modifier = Modifier.fillMaxSize()) {
                mapContent(Modifier.fillMaxSize())

                Column(
                    modifier = Modifier
                        .align(Alignment.TopCenter)
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 10.dp),
                ) {
                    StatusCard(
                        uiState = uiState,
                        onStart = onStart,
                        onPause = onPause,
                        onResume = onResume,
                        onStop = onStop,
                        onToggleLines = onToggleLines,
                        onToggleVoronoi = onToggleVoronoi,
                        onToggleRadar = onToggleRadar,
                        onCenterUser = onCenterUser,
                        onClearTrack = onClearTrack,
                    )
                }

                // 3-stage bottom sheet (Collapsed / Half / Expanded)
                val maxSheetHeight = when (sheetStage) {
                    BottomSheetStage.COLLAPSED -> if (isBubbleCompact) 64.dp else 96.dp
                    BottomSheetStage.HALF -> outerMaxHeight * 0.42f
                    BottomSheetStage.EXPANDED -> outerMaxHeight * 0.72f
                }
                Surface(
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .fillMaxWidth()
                        .heightIn(min = 56.dp, max = maxSheetHeight),
                    shape = RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp),
                    tonalElevation = 6.dp,
                    shadowElevation = 6.dp,
                ) {
                    Column(modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable {
                                    sheetStage = when (sheetStage) {
                                        BottomSheetStage.COLLAPSED -> BottomSheetStage.HALF
                                        BottomSheetStage.HALF -> BottomSheetStage.EXPANDED
                                        BottomSheetStage.EXPANDED -> BottomSheetStage.COLLAPSED
                                    }
                                }
                                .padding(vertical = 4.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                text = "周辺駅（${uiState.nearbyStations.size}件）",
                                style = MaterialTheme.typography.titleSmall,
                            )
                            Text(
                                text = when (sheetStage) {
                                    BottomSheetStage.COLLAPSED -> "展開 ▲"
                                    BottomSheetStage.HALF -> "さらに拡大 ▲"
                                    BottomSheetStage.EXPANDED -> "折りたたむ ▼"
                                },
                                style = MaterialTheme.typography.labelSmall,
                            )
                        }
                        if (sheetStage != BottomSheetStage.COLLAPSED) {
                            NearbyStationList(uiState.nearbyStations, Modifier.fillMaxWidth())
                        } else {
                            uiState.nearbyStations.firstOrNull()?.let { first ->
                                Text(
                                    text = "${first.station.name}（${first.station.primaryLineName}） / ${TrackingNotifications.formatDistance(first.distanceMeters)}",
                                    style = MaterialTheme.typography.bodySmall,
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    if (uiState.selectedClusterStations.isNotEmpty()) {
        AlertDialog(
            onDismissRequest = onDismissClusterDialog,
            title = {
                Text(
                    if (uiState.selectedClusterStations.size > 1) {
                        "同位置の駅候補（${uiState.selectedClusterStations.size}件）"
                    } else {
                        "駅詳細"
                    },
                )
            },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    uiState.selectedClusterStations.forEach { st ->
                        Text("${st.name}（${st.primaryLineName}） / ID: ${st.stationId}")
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = onDismissClusterDialog) { Text("閉じる") }
            },
        )
    }
}

@Composable
private fun StatusCard(
    uiState: HomeUiState,
    onStart: () -> Unit,
    onPause: () -> Unit,
    onResume: () -> Unit,
    onStop: () -> Unit,
    onToggleLines: () -> Unit,
    onToggleVoronoi: () -> Unit,
    onToggleRadar: () -> Unit,
    onCenterUser: () -> Unit,
    onClearTrack: () -> Unit,
) {
    Surface(
        shape = RoundedCornerShape(16.dp),
        tonalElevation = 4.dp,
        shadowElevation = 4.dp,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            val nearest = uiState.tracking.nearestStation
            Text(
                text = nearest?.let {
                    "最寄り: ${it.station.name}（${it.station.primaryLineName}） / ${TrackingNotifications.formatDistance(it.distanceMeters)}"
                } ?: "状態: ${uiState.tracking.trackingState}",
                style = MaterialTheme.typography.titleSmall,
            )
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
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
                OutlinedButton(onClick = onCenterUser) { Text("現在地") }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                FilterChip(
                    selected = uiState.settings.showLinePolylines,
                    onClick = onToggleLines,
                    label = { Text("路線") },
                )
                FilterChip(
                    selected = uiState.settings.showVoronoi,
                    onClick = onToggleVoronoi,
                    label = { Text("ボロノイ") },
                )
                FilterChip(
                    selected = uiState.settings.showRadarCircles,
                    onClick = onToggleRadar,
                    label = { Text("レーダー") },
                )
                if (uiState.showingTrackPoints) {
                    FilterChip(
                        selected = true,
                        onClick = onClearTrack,
                        label = { Text("軌跡×") },
                    )
                }
            }
            if (uiState.voronoiSuppressedReason != null) {
                Text(
                    text = "※広域表示のためボロノイ図を一時抑止しています",
                    style = MaterialTheme.typography.labelSmall,
                )
            }
        }
    }
}

@Composable
private fun NearbyStationList(
    stations: List<NearbyStation>,
    modifier: Modifier = Modifier,
) {
    LazyColumn(
        modifier = modifier,
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        items(stations, key = { it.station.stationId }) { item ->
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = 4.dp),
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
            onStart = {},
            onPause = {},
            onResume = {},
            onStop = {},
            onToggleLines = {},
            onToggleVoronoi = {},
            onToggleRadar = {},
            onCenterUser = {},
            onClearTrack = {},
            onDismissClusterDialog = {},
        )
    }
}
