package io.github.myurar1a.moyorie.feature.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import io.github.myurar1a.moyorie.core.model.AppSettings
import io.github.myurar1a.moyorie.core.model.DbMetadata
import io.github.myurar1a.moyorie.core.model.DistanceMode
import io.github.myurar1a.moyorie.core.model.MapEngine
import io.github.myurar1a.moyorie.core.model.MiniHudTapAction
import io.github.myurar1a.moyorie.core.model.ThemeMode
import io.github.myurar1a.moyorie.core.model.TtsTargetFilter

@Composable
fun SettingsScreen(
    uiState: SettingsUiState,
    onUpdateSettings: ((AppSettings) -> AppSettings) -> Unit,
    onUpdateStationDb: (forceIncludeExtra: Boolean?) -> Unit,
    onOpenOverlaySettings: () -> Unit,
    onOpenUsageAccessSettings: () -> Unit,
    onTestTtsSpeak: () -> Unit,
    onReopenOnboarding: () -> Unit,
    onDismissDbMessage: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val s = uiState.settings
    val extraCount = uiState.metadata?.extraStationCount ?: 0
    val advanced = SettingsRules.evaluateAdvanced(s, uiState.archivedAccessedCount, extraCount)

    var showExtraEnableDialog by remember { mutableStateOf(false) }
    var showExtraDisableDialog by remember { mutableStateOf(false) }
    var newPkgInput by remember { mutableStateOf("") }

    LazyColumn(
        modifier = modifier
            .fillMaxSize()
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        // 1. Tracking & logging
        item {
            SectionCard("測位・記録") {
                Text("測位間隔: ${s.minIntervalMs} ms")
                Slider(
                    value = s.minIntervalMs.toFloat().coerceIn(200f, 10_000f),
                    onValueChange = { value -> onUpdateSettings { it.copy(minIntervalMs = value.toLong()) } },
                    valueRange = 200f..10_000f,
                )
                if (SettingsRules.shouldShowSubSecondNote(s.minIntervalMs)) {
                    Text(
                        text = SettingsRules.NOTE_SUB_SECOND_INTERVAL,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.secondary,
                    )
                }
                SwitchRow("自動アクセス記録（autoFill）", s.autoFillEnabled) { on ->
                    onUpdateSettings { it.copy(autoFillEnabled = on) }
                }
                SwitchRow("GPSワープ許容（デフォルトON）", s.autoFillAllowWarp) { on ->
                    onUpdateSettings { it.copy(autoFillAllowWarp = on) }
                }
                SwitchRow("移動記録（track_points）", s.trackLogEnabled) { on ->
                    onUpdateSettings { it.copy(trackLogEnabled = on) }
                }
            }
        }

        // 2. Calculation & extraction
        item {
            SectionCard("計算・抽出") {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(
                        selected = s.distanceMode == DistanceMode.SIMPLE_APPROX,
                        onClick = { onUpdateSettings { it.copy(distanceMode = DistanceMode.SIMPLE_APPROX) } },
                        label = { Text("簡易計算") },
                    )
                    FilterChip(
                        selected = s.distanceMode == DistanceMode.GEODESIC_VINCENTY,
                        onClick = { onUpdateSettings { it.copy(distanceMode = DistanceMode.GEODESIC_VINCENTY) } },
                        label = { Text("精密計算 (Vincenty)") },
                    )
                }
                if (s.distanceMode == DistanceMode.GEODESIC_VINCENTY) {
                    Text(
                        text = SettingsRules.NOTE_GEODESIC_VORONOI,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.secondary,
                    )
                }
                Text("周辺駅抽出数: ${s.nearbyStationCount} 駅")
                Slider(
                    value = s.nearbyStationCount.toFloat(),
                    onValueChange = { v -> onUpdateSettings { it.copy(nearbyStationCount = v.toInt()) } },
                    valueRange = 3f..30f,
                )
            }
        }

        // 3. Map & theme
        item {
            SectionCard("地図・外観") {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    uiState.availableEngines.forEach { engine ->
                        FilterChip(
                            selected = s.mapEngine == engine,
                            onClick = { onUpdateSettings { it.copy(mapEngine = engine) } },
                            label = { Text(if (engine == MapEngine.MAPLIBRE) "MapLibre" else "Google Maps") },
                        )
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    ThemeMode.entries.forEach { mode ->
                        FilterChip(
                            selected = s.themeMode == mode,
                            onClick = { onUpdateSettings { it.copy(themeMode = mode) } },
                            label = {
                                Text(
                                    when (mode) {
                                        ThemeMode.SYSTEM -> "システム"
                                        ThemeMode.LIGHT -> "ライト"
                                        ThemeMode.DARK -> "ダーク"
                                    },
                                )
                            },
                        )
                    }
                }
                OutlinedTextField(
                    value = s.lightStyleUrl,
                    onValueChange = { v -> onUpdateSettings { it.copy(lightStyleUrl = v) } },
                    label = { Text("MapLibre ライトスタイルURL") },
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true,
                )
                OutlinedTextField(
                    value = s.darkStyleUrl,
                    onValueChange = { v -> onUpdateSettings { it.copy(darkStyleUrl = v) } },
                    label = { Text("MapLibre ダークスタイルURL") },
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true,
                )
            }
        }

        // 4. Notifications / TTS / Overlay / Suppression
        item {
            SectionCard("通知・TTS・オーバーレイ・抑止") {
                SwitchRow("TTS 読み上げ", s.ttsEnabled) { on ->
                    onUpdateSettings { it.copy(ttsEnabled = on) }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    TtsTargetFilter.entries.forEach { filter ->
                        FilterChip(
                            selected = s.ttsTargetFilter == filter,
                            onClick = { onUpdateSettings { it.copy(ttsTargetFilter = filter) } },
                            label = {
                                Text(
                                    when (filter) {
                                        TtsTargetFilter.ALL -> "全駅"
                                        TtsTargetFilter.UNACCESSED_ONLY -> "未アクセス"
                                        TtsTargetFilter.TARGET_ONLY -> "指定駅のみ"
                                    },
                                )
                            },
                        )
                    }
                }
                SwitchRow("指定駅接近は常に読み上げ", s.ttsAlwaysReadTargetAlert) { on ->
                    onUpdateSettings { it.copy(ttsAlwaysReadTargetAlert = on) }
                }
                SwitchRow("読み仮名優先（name_kana）", s.ttsPreferKana) { on ->
                    onUpdateSettings { it.copy(ttsPreferKana = on) }
                }
                OutlinedButton(onClick = onTestTtsSpeak) { Text("FGS内 TTS テスト発話") }

                Text(
                    text = if (uiState.canDrawOverlays) "オーバーレイ権限: 許可済み" else "オーバーレイ権限: 未許可（バナーのみ使用不可／通常通知へ自動代替なし）",
                    style = MaterialTheme.typography.bodySmall,
                )
                OutlinedButton(onClick = onOpenOverlaySettings) { Text("オーバーレイ権限を開く") }
                SwitchRow("通知バナーオーバーレイ", s.bannerOverlayEnabled) { on ->
                    onUpdateSettings { it.copy(bannerOverlayEnabled = on) }
                }
                SwitchRow("常駐ミニHUDオーバーレイ", s.miniHudEnabled) { on ->
                    onUpdateSettings { it.copy(miniHudEnabled = on) }
                }
                Text("ミニHUD透明度: ${(s.miniHudAlpha * 100).toInt()}%")
                Slider(
                    value = s.miniHudAlpha,
                    onValueChange = { v -> onUpdateSettings { it.copy(miniHudAlpha = v) } },
                    valueRange = 0.3f..1.0f,
                )
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    MiniHudTapAction.entries.forEach { act ->
                        FilterChip(
                            selected = s.miniHudTapAction == act,
                            onClick = { onUpdateSettings { it.copy(miniHudTapAction = act) } },
                            label = {
                                Text(
                                    when (act) {
                                        MiniHudTapAction.OPEN_APP -> "アプリ起動"
                                        MiniHudTapAction.EXPAND_RADAR -> "レーダー"
                                        MiniHudTapAction.EXPAND_MAPLIBRE -> "MapLibre"
                                    },
                                )
                            },
                        )
                    }
                }
                SwitchRow("対象アプリ起動中は音・TTS抑止", s.suppressWhenTargetAppForeground) { on ->
                    onUpdateSettings { it.copy(suppressWhenTargetAppForeground = on) }
                }
                OutlinedButton(onClick = onOpenUsageAccessSettings) { Text("使用状況へのアクセス設定") }
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                    OutlinedTextField(
                        value = newPkgInput,
                        onValueChange = { newPkgInput = it },
                        label = { Text("抑止パッケージ名（手動追加）") },
                        modifier = Modifier.weight(1f),
                        singleLine = true,
                    )
                    Button(
                        onClick = {
                            val pkg = newPkgInput.trim()
                            if (pkg.isNotEmpty()) {
                                onUpdateSettings { it.copy(targetAppPackages = it.targetAppPackages + pkg) }
                                newPkgInput = ""
                            }
                        },
                    ) { Text("追加") }
                }
                s.targetAppPackages.forEach { pkg ->
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(pkg, style = MaterialTheme.typography.bodySmall)
                        TextButton(onClick = {
                            onUpdateSettings { it.copy(targetAppPackages = it.targetAppPackages - pkg) }
                        }) { Text("削除") }
                    }
                }
            }
        }

        // 5. Station DB online update
        item {
            SectionCard("駅データベース管理") {
                val meta = uiState.metadata
                Text(
                    text = if (meta != null) {
                        "現行版: ${meta.versionTag}（駅 ${meta.stationCount} / 拡張 ${meta.extraStationCount} / 路線 ${meta.lineCount}）"
                    } else {
                        "現行版: 読み込み中"
                    },
                    style = MaterialTheme.typography.bodySmall,
                )
                Button(onClick = { onUpdateStationDb(null) }, enabled = !uiState.isUpdatingDb) {
                    Text(if (uiState.isUpdatingDb) "更新中..." else "オンライン更新チェック・適用")
                }
                uiState.dbStatusMessage?.let { msg ->
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween, modifier = Modifier.fillMaxWidth()) {
                        Text(msg, modifier = Modifier.weight(1f), style = MaterialTheme.typography.bodySmall)
                        TextButton(onClick = onDismissDbMessage) { Text("OK") }
                    }
                }
            }
        }

        // 6. Mandatory "高度な設定" (3 exact items)
        item {
            SectionCard("高度な設定") {
                // a. showArchivedAccessedStations
                Column(modifier = Modifier.alpha(if (advanced.archivedEnabled) 1f else 0.5f)) {
                    SwitchRow(
                        label = SettingsRules.TITLE_SHOW_ARCHIVED,
                        checked = s.showArchivedAccessedStations && advanced.archivedEnabled,
                        enabled = advanced.archivedEnabled,
                    ) { on ->
                        onUpdateSettings { it.copy(showArchivedAccessedStations = on) }
                    }
                    Text(SettingsRules.DESC_SHOW_ARCHIVED, style = MaterialTheme.typography.bodySmall)
                    Text(advanced.archivedStatusText, style = MaterialTheme.typography.labelSmall)
                }

                // b. includeExtraDataset
                Column {
                    SwitchRow(
                        label = SettingsRules.TITLE_INCLUDE_EXTRA,
                        checked = s.includeExtraDataset,
                        enabled = !uiState.isUpdatingDb,
                    ) { checked ->
                        if (checked) showExtraEnableDialog = true else showExtraDisableDialog = true
                    }
                    Text(SettingsRules.DESC_INCLUDE_EXTRA, style = MaterialTheme.typography.bodySmall)
                }

                // c. showExtraClosedStations
                Column(modifier = Modifier.alpha(if (advanced.extraDisplayEnabled) 1f else 0.5f)) {
                    SwitchRow(
                        label = SettingsRules.TITLE_SHOW_EXTRA_CLOSED,
                        checked = s.showExtraClosedStations && advanced.extraDisplayEnabled,
                        enabled = advanced.extraDisplayEnabled,
                    ) { on ->
                        onUpdateSettings { it.copy(showExtraClosedStations = on) }
                    }
                    Text(SettingsRules.DESC_SHOW_EXTRA_CLOSED, style = MaterialTheme.typography.bodySmall)
                }
            }
        }

        // 7. Phase 5 flavor-gated placeholders
        if (uiState.privilegeSupported) {
            item {
                SectionCard("特権管理（privileged専用）") {
                    Text("バックエンド: ${uiState.privilegeBackendName}（Root/Shizuku・診断機能は Phase 5 で実装）", style = MaterialTheme.typography.bodySmall)
                }
            }
        }
        if (uiState.updaterSupported) {
            item {
                SectionCard("アプリ更新（direct専用）") {
                    Text("配布チャネル: ${uiState.updaterChannelName}（GithubAppUpdater は Phase 5 で実装）", style = MaterialTheme.typography.bodySmall)
                }
            }
        }

        // 8. Credits & Onboarding replay
        item {
            SectionCard("クレジット・ライセンス") {
                Text(
                    text = SettingsRules.buildLicenseCreditsText(includesExtra = s.includeExtraDataset || extraCount > 0),
                    style = MaterialTheme.typography.bodySmall,
                )
                OutlinedButton(onClick = onReopenOnboarding) {
                    Text("初回権限ガイドを再表示")
                }
            }
        }
    }

    if (showExtraEnableDialog) {
        AlertDialog(
            onDismissRequest = { showExtraEnableDialog = false },
            title = { Text("拡張廃駅データ（extra）の取り込み") },
            text = { Text("out/main/ を正本としたまま、out/extra/（追加約6.5MB）を取得して駅メモ未登録の廃駅・廃線を追加取り込みしますか？") },
            confirmButton = {
                TextButton(onClick = {
                    showExtraEnableDialog = false
                    onUpdateStationDb(true)
                }) { Text("取得して取り込む") }
            },
            dismissButton = {
                TextButton(onClick = { showExtraEnableDialog = false }) { Text("キャンセル") }
            },
        )
    }

    if (showExtraDisableDialog) {
        AlertDialog(
            onDismissRequest = { showExtraDisableDialog = false },
            title = { Text("out/main/ のみに戻す") },
            text = { Text("拡張廃駅データを除外し、out/main/ のみで駅データベースを再構築しますか？") },
            confirmButton = {
                TextButton(onClick = {
                    showExtraDisableDialog = false
                    onUpdateStationDb(false)
                }) { Text("mainのみに戻す") }
            },
            dismissButton = {
                TextButton(onClick = { showExtraDisableDialog = false }) { Text("キャンセル") }
            },
        )
    }
}

@Composable
private fun SectionCard(title: String, content: @Composable () -> Unit) {
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(title, style = MaterialTheme.typography.titleMedium)
            content()
        }
    }
}

@Composable
private fun SwitchRow(
    label: String,
    checked: Boolean,
    enabled: Boolean = true,
    onCheckedChange: (Boolean) -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(label, modifier = Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
        Switch(checked = checked, onCheckedChange = onCheckedChange, enabled = enabled)
    }
}

@Preview(showBackground = true)
@Composable
private fun SettingsScreenPreview() {
    MaterialTheme {
        SettingsScreen(
            uiState = SettingsUiState(
                settings = AppSettings(minIntervalMs = 500L),
                metadata = DbMetadata(versionTag = "v20261225", stationCount = 9372, extraStationCount = 0, lineCount = 636, updatedAt = 0L),
                archivedAccessedCount = 0,
            ),
            onUpdateSettings = {},
            onUpdateStationDb = {},
            onOpenOverlaySettings = {},
            onOpenUsageAccessSettings = {},
            onTestTtsSpeak = {},
            onReopenOnboarding = {},
            onDismissDbMessage = {},
        )
    }
}
