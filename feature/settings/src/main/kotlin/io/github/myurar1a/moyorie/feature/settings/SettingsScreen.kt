package io.github.myurar1a.moyorie.feature.settings

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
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
import io.github.myurar1a.moyorie.core.model.NearbyLimitType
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
    onDismissSettingsMessage: () -> Unit = {},
    modifier: Modifier = Modifier,
) {
    val s = uiState.settings
    val extraCount = uiState.metadata?.extraStationCount ?: 0
    val advanced = SettingsRules.evaluateAdvanced(s, uiState.archivedAccessedCount, extraCount)

    var showExtraEnableDialog by rememberSaveable { mutableStateOf(false) }
    var showExtraDisableDialog by rememberSaveable { mutableStateOf(false) }
    var newPkgInput by rememberSaveable { mutableStateOf("") }
    var customCooldownInput by remember(s.reNotifyCooldownMinutes) {
        mutableStateOf(s.reNotifyCooldownMinutes.toString())
    }

    Surface(
        modifier = modifier.fillMaxSize(),
        color = MaterialTheme.colorScheme.background,
    ) {
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .padding(horizontal = 16.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            uiState.settingsStatusMessage?.let { msg ->
                item {
                    Card(modifier = Modifier.fillMaxWidth()) {
                        Row(
                            modifier = Modifier.fillMaxWidth().padding(12.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(msg, modifier = Modifier.weight(1f), style = MaterialTheme.typography.bodySmall)
                            TextButton(onClick = onDismissSettingsMessage) { Text("閉じる") }
                        }
                    }
                }
            }
            // 1. Tracking & logging
            item {
                AccordionSectionCard(title = "測位・記録", initiallyExpanded = true) {
                    Text("測位間隔: ${s.minIntervalMs} ms")
                    SettingSlider(
                        value = s.minIntervalMs.toFloat().coerceIn(200f, 10_000f),
                        valueRange = 200f..10_000f,
                        onCommit = { value -> onUpdateSettings { it.copy(minIntervalMs = value.toLong()) } },
                    )
                    if (SettingsRules.shouldShowSubSecondNote(s.minIntervalMs)) {
                        Text(
                            text = SettingsRules.NOTE_SUB_SECOND_INTERVAL,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.secondary,
                        )
                    }
                    SwitchRow("自動アクセス記録", s.autoFillEnabled) { on ->
                        onUpdateSettings { it.copy(autoFillEnabled = on) }
                    }
                    SwitchRow("急激な位置変化（ワープ）も記録する", s.autoFillAllowWarp) { on ->
                        onUpdateSettings { it.copy(autoFillAllowWarp = on) }
                    }
                    SwitchRow("移動記録（GPSログ）", s.trackLogEnabled) { on ->
                        onUpdateSettings { it.copy(trackLogEnabled = on) }
                    }
                    Text("最小移動距離: ${SettingsRules.clampMinDistanceMeters(s.minDistanceMeters).toInt()} m")
                    SettingSlider(
                        value = SettingsRules.clampMinDistanceMeters(s.minDistanceMeters),
                        valueRange = 0f..100f,
                        onCommit = { v -> onUpdateSettings { it.copy(minDistanceMeters = v) } },
                    )
                    Text("自動記録する最大測位誤差: ${SettingsRules.clampAutoFillMaxAccuracyMeters(s.autoFillMaxAccuracyMeters).toInt()} m")
                    SettingSlider(
                        value = SettingsRules.clampAutoFillMaxAccuracyMeters(s.autoFillMaxAccuracyMeters),
                        valueRange = 10f..500f,
                        onCommit = { v -> onUpdateSettings { it.copy(autoFillMaxAccuracyMeters = v) } },
                    )
                    Text("移動記録の最小間隔: ${SettingsRules.clampTrackLogMinIntervalMs(s.trackLogMinIntervalMs) / 1000} 秒")
                    SettingSlider(
                        value = SettingsRules.clampTrackLogMinIntervalMs(s.trackLogMinIntervalMs).toFloat(),
                        valueRange = 1_000f..60_000f,
                        onCommit = { v -> onUpdateSettings { it.copy(trackLogMinIntervalMs = v.toLong()) } },
                    )
                    Text("移動記録の最小距離: ${SettingsRules.clampTrackLogMinDistanceMeters(s.trackLogMinDistanceMeters).toInt()} m")
                    SettingSlider(
                        value = SettingsRules.clampTrackLogMinDistanceMeters(s.trackLogMinDistanceMeters),
                        valueRange = 0f..200f,
                        onCommit = { v -> onUpdateSettings { it.copy(trackLogMinDistanceMeters = v) } },
                    )
                    Text("移動記録の誤差フィルタ: ${SettingsRules.clampTrackLogAccuracyFilterMeters(s.trackLogAccuracyFilterMeters).toInt()} m")
                    SettingSlider(
                        value = SettingsRules.clampTrackLogAccuracyFilterMeters(s.trackLogAccuracyFilterMeters),
                        valueRange = 10f..500f,
                        onCommit = { v -> onUpdateSettings { it.copy(trackLogAccuracyFilterMeters = v) } },
                    )
                    Text("移動記録の保持日数: ${SettingsRules.clampTrackRetentionDays(s.trackRetentionDays)} 日")
                    SettingSlider(
                        value = SettingsRules.clampTrackRetentionDays(s.trackRetentionDays).toFloat(),
                        valueRange = 1f..365f,
                        onCommit = { v -> onUpdateSettings { it.copy(trackRetentionDays = v.toInt()) } },
                    )
                    Text("移動記録の上限サイズ: ${SettingsRules.clampTrackMaxSizeMb(s.trackMaxSizeMb)} MB")
                    SettingSlider(
                        value = SettingsRules.clampTrackMaxSizeMb(s.trackMaxSizeMb).toFloat(),
                        valueRange = 5f..500f,
                        onCommit = { v -> onUpdateSettings { it.copy(trackMaxSizeMb = v.toInt()) } },
                    )
                }
            }

            // 2. Calculation, nearby extraction & distance circles
            item {
                AccordionSectionCard(title = "計算・周辺駅・距離サークル", initiallyExpanded = true) {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        FilterChip(
                            selected = s.distanceMode == DistanceMode.SIMPLE_APPROX,
                            onClick = { onUpdateSettings { it.copy(distanceMode = DistanceMode.SIMPLE_APPROX) } },
                            label = { Text("簡易計算") },
                        )
                        FilterChip(
                            selected = s.distanceMode == DistanceMode.GEODESIC_VINCENTY,
                            onClick = { onUpdateSettings { it.copy(distanceMode = DistanceMode.GEODESIC_VINCENTY) } },
                            label = { Text("精密計算（楕円体モデル）") },
                        )
                    }
                    if (s.distanceMode == DistanceMode.GEODESIC_VINCENTY) {
                        Text(
                            text = SettingsRules.NOTE_GEODESIC_VORONOI,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.secondary,
                        )
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        NearbyLimitType.entries.forEach { type ->
                            FilterChip(
                                selected = s.nearbyLimitType == type,
                                onClick = { onUpdateSettings { it.copy(nearbyLimitType = type) } },
                                label = {
                                    Text(
                                        when (type) {
                                            NearbyLimitType.COUNT -> "件数"
                                            NearbyLimitType.RADIUS -> "半径"
                                            NearbyLimitType.BOTH -> "件数＋半径"
                                        },
                                    )
                                },
                            )
                        }
                    }
                    Text("周辺駅抽出数: ${s.nearbyStationCount} 駅")
                    SettingSlider(
                        value = s.nearbyStationCount.toFloat().coerceIn(3f, 30f),
                        valueRange = 3f..30f,
                        onCommit = { v -> onUpdateSettings { it.copy(nearbyStationCount = v.toInt()) } },
                    )
                    Text("周辺駅抽出半径: ${"%.1f".format(SettingsRules.clampNearbyRadiusKm(s.nearbyRadiusKm))} km")
                    SettingSlider(
                        value = SettingsRules.clampNearbyRadiusKm(s.nearbyRadiusKm).toFloat(),
                        valueRange = 0.5f..50f,
                        onCommit = { v -> onUpdateSettings { it.copy(nearbyRadiusKm = v.toDouble()) } },
                    )
                    SwitchRow("距離サークル（同心円）を表示", s.showRadarCircles) { on ->
                        onUpdateSettings { it.copy(showRadarCircles = on) }
                    }
                    Text("サークル基準間隔: ${s.distanceCircleIntervalMeters} m")
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        listOf(250, 500, 1_000, 2_000, 5_000).forEach { interval ->
                            FilterChip(
                                selected = s.distanceCircleIntervalMeters == interval,
                                onClick = { onUpdateSettings { it.copy(distanceCircleIntervalMeters = interval) } },
                                label = { Text("${interval}m") },
                            )
                        }
                    }
                    Text("サークル個数: ${s.distanceCircleCount} 個")
                    SettingSlider(
                        value = s.distanceCircleCount.toFloat().coerceIn(1f, 10f),
                        valueRange = 1f..10f,
                        steps = 8,
                        onCommit = { v -> onUpdateSettings { it.copy(distanceCircleCount = v.toInt().coerceIn(1, 10)) } },
                    )
                }
            }

            // 3. Map & appearance
            item {
                AccordionSectionCard(title = "地図・外観", initiallyExpanded = true) {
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
                    StyleUrlField(
                        label = "ライト地図スタイルURL",
                        savedValue = s.lightStyleUrl,
                        defaultValue = AppSettings.DEFAULT_LIGHT_STYLE_URL,
                        onApply = { v -> onUpdateSettings { it.copy(lightStyleUrl = v) } },
                    )
                    StyleUrlField(
                        label = "ダーク地図スタイルURL",
                        savedValue = s.darkStyleUrl,
                        defaultValue = AppSettings.DEFAULT_DARK_STYLE_URL,
                        onApply = { v -> onUpdateSettings { it.copy(darkStyleUrl = v) } },
                    )
                    Text(
                        text = "スタイルURLを変更すると、そのホストへ表示範囲に対応するタイル要求が送信されます。信頼できる事業者のURLのみ設定してください。",
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
            }

            // 4. Notifications / Re-notify cooldown / TTS / Overlay / Suppression
            item {
                AccordionSectionCard(title = "通知・読み上げ・オーバーレイ", initiallyExpanded = true) {
                    Text("再通知クールダウン: ${if (s.reNotifyCooldownMinutes == 0) "0分（常に通知）" else "${s.reNotifyCooldownMinutes}分"}")
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        listOf(0, 1, 5, 10, 30).forEach { min ->
                            FilterChip(
                                selected = s.reNotifyCooldownMinutes == min,
                                onClick = { onUpdateSettings { it.copy(reNotifyCooldownMinutes = min) } },
                                label = { Text(if (min == 0) "常に" else "${min}分") },
                            )
                        }
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                        OutlinedTextField(
                            value = customCooldownInput,
                            onValueChange = { customCooldownInput = it.filter(Char::isDigit) },
                            label = { Text("カスタム（分）") },
                            modifier = Modifier.weight(1f),
                            singleLine = true,
                        )
                        OutlinedButton(onClick = {
                            val parsed = customCooldownInput.toIntOrNull()?.coerceIn(0, 1440) ?: return@OutlinedButton
                            onUpdateSettings { it.copy(reNotifyCooldownMinutes = parsed) }
                        }) { Text("適用") }
                    }

                    SwitchRow("アクセス済み駅の通知音を変える", s.distinctAccessNotification) { on ->
                        onUpdateSettings { it.copy(distinctAccessNotification = on) }
                    }
                    Text("指定駅接近の既定半径: ${SettingsRules.clampDefaultTargetRadiusMeters(s.defaultTargetRadiusMeters)} m")
                    SettingSlider(
                        value = SettingsRules.clampDefaultTargetRadiusMeters(s.defaultTargetRadiusMeters).toFloat(),
                        valueRange = 50f..2_000f,
                        onCommit = { v -> onUpdateSettings { it.copy(defaultTargetRadiusMeters = v.toInt()) } },
                    )
                    SwitchRow("音声読み上げ（TTS）", s.ttsEnabled) { on ->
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
                    SwitchRow("読み仮名で読み上げ", s.ttsPreferKana) { on ->
                        onUpdateSettings { it.copy(ttsPreferKana = on) }
                    }
                    Text("読み上げ速度: ${"%.1f".format(SettingsRules.clampTtsSpeechRate(s.ttsSpeechRate))} 倍")
                    SettingSlider(
                        value = SettingsRules.clampTtsSpeechRate(s.ttsSpeechRate),
                        valueRange = 0.5f..2.0f,
                        onCommit = { v -> onUpdateSettings { it.copy(ttsSpeechRate = v) } },
                    )
                    OutlinedButton(onClick = onTestTtsSpeak) { Text("音声読み上げテスト") }

                    Text(
                        text = if (uiState.canDrawOverlays) "オーバーレイ権限: 許可済み" else "オーバーレイ権限: 未許可（バナーのみ使用不可／通常通知へ自動代替なし）",
                        style = MaterialTheme.typography.bodySmall,
                    )
                    OutlinedButton(onClick = onOpenOverlaySettings) { Text("オーバーレイ権限を開く") }
                    SwitchRow("通知バナーオーバーレイ", s.bannerOverlayEnabled) { on ->
                        onUpdateSettings { it.copy(bannerOverlayEnabled = on) }
                    }
                    Text("通知バナー表示時間: ${SettingsRules.clampBannerDurationSec(s.bannerDurationSec)} 秒")
                    SettingSlider(
                        value = SettingsRules.clampBannerDurationSec(s.bannerDurationSec).toFloat(),
                        valueRange = 1f..15f,
                        steps = 13,
                        onCommit = { v -> onUpdateSettings { it.copy(bannerDurationSec = v.toInt()) } },
                    )
                    SwitchRow("常駐ミニHUDオーバーレイ", s.miniHudEnabled) { on ->
                        onUpdateSettings { it.copy(miniHudEnabled = on) }
                    }
                    Text("ミニHUD透明度: ${(s.miniHudAlpha * 100).toInt()}%")
                    SettingSlider(
                        value = s.miniHudAlpha.coerceIn(0.3f, 1.0f),
                        valueRange = 0.3f..1.0f,
                        onCommit = { v -> onUpdateSettings { it.copy(miniHudAlpha = v) } },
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
                                            MiniHudTapAction.EXPAND_RADAR -> "簡易ミニマップ"
                                            MiniHudTapAction.EXPAND_MAPLIBRE -> "地図展開"
                                        },
                                    )
                                },
                            )
                        }
                    }
                    SwitchRow("対象アプリ起動中は音・読み上げを抑止", s.suppressWhenTargetAppForeground) { on ->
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
                AccordionSectionCard(title = "駅データベース管理", initiallyExpanded = true) {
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
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Text(msg, modifier = Modifier.weight(1f), style = MaterialTheme.typography.bodySmall)
                            TextButton(onClick = onDismissDbMessage) { Text("OK") }
                        }
                    }
                }
            }

            // 6. Mandatory "高度な設定" (DEFAULT COLLAPSED per requirement #12)
            item {
                AccordionSectionCard(title = "高度な設定", initiallyExpanded = false) {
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
                    AccordionSectionCard(title = "特権管理", initiallyExpanded = false) {
                        Text("バックエンド: ${uiState.privilegeBackendName}（次フェーズで実装予定）", style = MaterialTheme.typography.bodySmall)
                    }
                }
            }
            if (uiState.updaterSupported) {
                item {
                    AccordionSectionCard(title = "アプリ更新", initiallyExpanded = false) {
                        Text("配布チャネル: ${uiState.updaterChannelName}（次フェーズで実装予定）", style = MaterialTheme.typography.bodySmall)
                    }
                }
            }

            // 8. Credits & Licenses (DEFAULT COLLAPSED per requirement #12)
            item {
                AccordionSectionCard(title = "クレジット・ライセンス", initiallyExpanded = false) {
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


/**
 * Slider whose thumb is driven by local drag state and which persists only
 * on release. Binding the thumb directly to the async DataStore value made
 * it jump back during a drag, and writing on every drag event hammered
 * DataStore with intermediate values.
 */
@Composable
private fun SettingSlider(
    value: Float,
    valueRange: ClosedFloatingPointRange<Float>,
    steps: Int = 0,
    onCommit: (Float) -> Unit,
) {
    var dragValue by remember { mutableStateOf<Float?>(null) }
    Slider(
        value = dragValue ?: value,
        onValueChange = { dragValue = it },
        onValueChangeFinished = {
            dragValue?.let(onCommit)
            dragValue = null
        },
        valueRange = valueRange,
        steps = steps,
    )
}

/**
 * Style URL editor with a local draft. The previous field wrote every
 * keystroke to DataStore (dropping characters when the async value lagged,
 * and making the map try to load each half-typed URL). The draft is only
 * persisted on explicit apply, after https validation.
 */
@Composable
private fun StyleUrlField(
    label: String,
    savedValue: String,
    defaultValue: String,
    onApply: (String) -> Unit,
) {
    var draft by rememberSaveable(label) { mutableStateOf(savedValue) }
    var lastSavedValue by rememberSaveable(label) { mutableStateOf(savedValue) }
    var error by rememberSaveable(label) { mutableStateOf<String?>(null) }
    // Follow external changes (e.g. backup restore) only while not editing:
    // if the draft still equals the previously saved value, it is not a
    // user edit, so it can track the new saved value.
    LaunchedEffect(savedValue) {
        if (draft == lastSavedValue) {
            draft = savedValue
            error = null
        }
        lastSavedValue = savedValue
    }
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        OutlinedTextField(
            value = draft,
            onValueChange = {
                draft = it
                error = null
            },
            label = { Text(label) },
            modifier = Modifier.fillMaxWidth(),
            singleLine = true,
            isError = error != null,
            supportingText = error?.let { msg -> { Text(msg) } },
        )
        if (draft.trim() != savedValue) {
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Button(onClick = {
                    val validationError = SettingsRules.validateStyleUrl(draft)
                    if (validationError != null) {
                        error = validationError
                    } else {
                        onApply(draft.trim())
                    }
                }) { Text("適用") }
                OutlinedButton(onClick = {
                    draft = savedValue
                    error = null
                }) { Text("元に戻す") }
            }
        }
        if (savedValue != defaultValue) {
            TextButton(onClick = {
                draft = defaultValue
                error = null
                onApply(defaultValue)
            }) { Text("既定のスタイルに戻す") }
        }
    }
}

@Composable
private fun AccordionSectionCard(
    title: String,
    initiallyExpanded: Boolean,
    content: @Composable () -> Unit,
) {
    var expanded by rememberSaveable(title) { mutableStateOf(initiallyExpanded) }
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { expanded = !expanded },
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(title, style = MaterialTheme.typography.titleMedium)
                Text(if (expanded) "▲" else "▼", style = MaterialTheme.typography.labelLarge)
            }
            if (expanded) {
                content()
            }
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
            onUpdateSettings = {}, onUpdateStationDb = {}, onOpenOverlaySettings = {},
            onOpenUsageAccessSettings = {}, onTestTtsSpeak = {}, onReopenOnboarding = {},
            onDismissDbMessage = {},
        )
    }
}
