package io.github.myurar1a.moyorie.feature.settings

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import io.github.myurar1a.moyorie.core.model.AppSettings
import io.github.myurar1a.moyorie.core.model.DbMetadata
import io.github.myurar1a.moyorie.core.model.DistanceMode
import io.github.myurar1a.moyorie.core.model.MapEngine
import io.github.myurar1a.moyorie.core.model.MapThemeMode
import io.github.myurar1a.moyorie.core.model.MiniHudTapAction
import io.github.myurar1a.moyorie.core.model.NearbyLimitType
import io.github.myurar1a.moyorie.core.model.ReNotifyMode
import io.github.myurar1a.moyorie.core.model.ThemeMode
import io.github.myurar1a.moyorie.core.model.TtsTargetFilter
import io.github.myurar1a.moyorie.core.ui.AccessedFillColorSelector
import io.github.myurar1a.moyorie.core.ui.ColorMath
import io.github.myurar1a.moyorie.core.ui.HsvColorPicker
import io.github.myurar1a.moyorie.core.ui.PresetCatalog
import io.github.myurar1a.moyorie.core.ui.PresetNumericField
import io.github.myurar1a.moyorie.core.ui.PresetRangeField
import io.github.myurar1a.moyorie.core.ui.SettingEnumChipRow
import io.github.myurar1a.moyorie.core.ui.SettingSwitchRow
import io.github.myurar1a.moyorie.core.ui.SettingsValueFormat
import io.github.myurar1a.moyorie.core.ui.StationPinColorModeSelector
import io.github.myurar1a.moyorie.core.ui.argbLongToColor
import kotlin.math.roundToInt

/** Detail screens reachable from inside the settings tab. */
private enum class SettingsDetail {
    NONE,
    TRACK_LOG,
    RENOTIFY,
    MAP_COLORS,
    STYLE_URLS,
    BANNER,
    VIBRATION,
    SUPPRESS_PACKAGES,
}

/**
 * Settings tab: 12 accordion categories (large rounded cards with icon
 * chips; none starts expanded), grouped detail screens for
 * dense sub-settings, and stepped-slider + custom fields for every
 * numeric value. List scroll and expansion state are hoisted above the
 * detail switch so returning from a detail screen restores them.
 *
 * Vibration test playback is implemented inside feature:settings
 * (VibrationTestPlayer), so this screen does not depend on
 * feature:tracking for it. [onRefetchStationDataForAttr]
 * forces a station DB rebuild to pick up Ekimemo attribute data.
 */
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
    onRefetchStationDataForAttr: () -> Unit = {},
    modifier: Modifier = Modifier,
) {
    val s = uiState.settings
    val extraCount = uiState.metadata?.extraStationCount ?: 0
    val advanced = SettingsRules.evaluateAdvanced(s, uiState.archivedAccessedCount, extraCount)

    var detailName by rememberSaveable { mutableStateOf(SettingsDetail.NONE.name) }
    val detail = SettingsDetail.entries.firstOrNull { it.name == detailName } ?: SettingsDetail.NONE
    BackHandler(enabled = detail != SettingsDetail.NONE) {
        detailName = SettingsDetail.NONE.name
    }

    // Hoisted above the list/detail switch: returning from a detail
    // screen restores the list scroll position and expanded categories.
    val listState = rememberLazyListState()
    val expandedStates = remember { mutableStateMapOf<String, Boolean>() }

    var showExtraEnableDialog by rememberSaveable { mutableStateOf(false) }
    var showExtraDisableDialog by rememberSaveable { mutableStateOf(false) }
    var newPkgInput by rememberSaveable { mutableStateOf("") }

    Surface(
        modifier = modifier.fillMaxSize(),
        color = MaterialTheme.colorScheme.background,
    ) {
        when (detail) {
            SettingsDetail.NONE -> SettingsCategoryList(
                listState = listState,
                expandedStates = expandedStates,
                uiState = uiState,
                advanced = advanced,
                onUpdateSettings = onUpdateSettings,
                onUpdateStationDb = onUpdateStationDb,
                onOpenOverlaySettings = onOpenOverlaySettings,
                onOpenUsageAccessSettings = onOpenUsageAccessSettings,
                onTestTtsSpeak = onTestTtsSpeak,
                onReopenOnboarding = onReopenOnboarding,
                onDismissDbMessage = onDismissDbMessage,
                onDismissSettingsMessage = onDismissSettingsMessage,
                onOpenDetail = { detailName = it.name },
                onRequestExtraEnable = { showExtraEnableDialog = true },
                onRequestExtraDisable = { showExtraDisableDialog = true },
            )

            SettingsDetail.TRACK_LOG -> DetailScaffold(
                title = "移動記録の詳細",
                onBack = { detailName = SettingsDetail.NONE.name },
            ) {
                SettingSwitchRow(
                    title = "移動記録（GPSログ）",
                    description = SettingsDescriptions.TRACK_LOG,
                    checked = s.trackLogEnabled,
                ) { on -> onUpdateSettings { it.copy(trackLogEnabled = on) } }
                SettingSwitchRow(
                    title = "測位間隔と同一にする",
                    description = SettingsDescriptions.TRACK_LOG_SYNC_INTERVAL,
                    checked = s.trackLogSyncIntervalWithLocation,
                    enabled = s.trackLogEnabled,
                ) { on -> onUpdateSettings { it.copy(trackLogSyncIntervalWithLocation = on) } }
                if (s.trackLogSyncIntervalWithLocation) {
                    Text(
                        "現在の最小間隔: ${SettingsValueFormat.formatIntervalMs(s.minIntervalMs)}（測位間隔）",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                IntervalField(
                    title = "移動記録の最小間隔",
                    description = SettingsDescriptions.TRACK_LOG_MIN_INTERVAL,
                    valueMs = s.trackLogMinIntervalMs,
                    presetsMs = PresetCatalog.trackLogMinIntervalMs,
                    customRangeMs = 1_000f..60_000f,
                    sliderRangeMs = 1_000f..60_000f,
                    enabled = s.trackLogEnabled && !s.trackLogSyncIntervalWithLocation,
                ) { v -> onUpdateSettings { it.copy(trackLogMinIntervalMs = v) } }
                FloatField(
                    title = "移動記録の最小距離",
                    description = SettingsDescriptions.TRACK_LOG_MIN_DISTANCE,
                    value = s.trackLogMinDistanceMeters,
                    presets = PresetCatalog.trackLogMinDistanceMeters,
                    format = { SettingsValueFormat.formatMeters(it) },
                    range = 0f..200f,
                    enabled = s.trackLogEnabled,
                ) { v -> onUpdateSettings { it.copy(trackLogMinDistanceMeters = v) } }
                FloatField(
                    title = "移動記録の誤差フィルタ",
                    description = SettingsDescriptions.TRACK_LOG_ACCURACY_FILTER,
                    value = s.trackLogAccuracyFilterMeters,
                    presets = PresetCatalog.trackLogAccuracyFilterMeters,
                    format = { SettingsValueFormat.formatMeters(it) },
                    range = 10f..500f,
                    enabled = s.trackLogEnabled,
                ) { v -> onUpdateSettings { it.copy(trackLogAccuracyFilterMeters = v) } }
                IntField(
                    title = "移動記録の保持日数",
                    description = SettingsDescriptions.TRACK_RETENTION,
                    value = s.trackRetentionDays,
                    presets = PresetCatalog.trackRetentionDays,
                    format = { if (it == -1) "無制限" else "${it}日" },
                    range = 1..365,
                    enabled = s.trackLogEnabled,
                    allowUnlimited = true,
                ) { v -> onUpdateSettings { it.copy(trackRetentionDays = v) } }
                IntField(
                    title = "移動記録の上限サイズ",
                    description = SettingsDescriptions.TRACK_MAX_SIZE,
                    value = s.trackMaxSizeMb,
                    presets = PresetCatalog.trackMaxSizeMb,
                    format = { if (it == -1) "無制限" else "${it}MB" },
                    range = 5..500,
                    enabled = s.trackLogEnabled,
                    allowUnlimited = true,
                ) { v -> onUpdateSettings { it.copy(trackMaxSizeMb = v) } }
            }

            SettingsDetail.RENOTIFY -> DetailScaffold(
                title = "最寄駅のリマインダ通知",
                onBack = { detailName = SettingsDetail.NONE.name },
            ) {
                Text(
                    SettingsDescriptions.RENOTIFY,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                SettingEnumChipRow(
                    title = "リマインダ通知モード",
                    options = listOf(
                        ReNotifyMode.OFF to "OFF",
                        ReNotifyMode.FIXED to "固定間隔",
                        ReNotifyMode.RANDOM to "ランダム間隔",
                    ),
                    selected = s.reNotifyMode,
                ) { mode -> onUpdateSettings { it.copy(reNotifyMode = mode) } }
                IntField(
                    title = "固定間隔",
                    description = SettingsDescriptions.RENOTIFY_FIXED,
                    value = s.reNotifyFixedSecondsResolved(),
                    presets = PresetCatalog.reNotifyFixedSeconds,
                    format = { SettingsDescriptions.formatSeconds(it) },
                    range = 1..7200,
                    enabled = s.reNotifyMode == ReNotifyMode.FIXED,
                ) { v ->
                    onUpdateSettings {
                        it.copy(reNotifyFixedSeconds = v.coerceIn(1, 7200))
                    }
                }
                PresetRangeField(
                    title = "ランダム間隔",
                    description = SettingsDescriptions.RENOTIFY_RANDOM,
                    minValue = s.reNotifyRandomSecondsResolved().first,
                    maxValue = s.reNotifyRandomSecondsResolved().last,
                    presets = PresetCatalog.reNotifyRandomSeconds,
                    format = { SettingsDescriptions.formatSeconds(it) },
                    customRange = 1..7200,
                    enabled = s.reNotifyMode == ReNotifyMode.RANDOM,
                ) { min, max ->
                    onUpdateSettings {
                        it.copy(
                            reNotifyRandomMinSeconds = min,
                            reNotifyRandomMaxSeconds = max,
                        )
                    }
                }
                SettingSwitchRow(
                    title = "バナー・読み上げも連動する",
                    description = SettingsDescriptions.RENOTIFY_BANNER_TTS,
                    checked = s.reNotifyWithBannerAndTts,
                    enabled = s.reNotifyMode != ReNotifyMode.OFF,
                ) { on -> onUpdateSettings { it.copy(reNotifyWithBannerAndTts = on) } }
                SettingSwitchRow(
                    title = "一時停止中もリマインダ通知を続ける",
                    description = SettingsDescriptions.RENOTIFY_DURING_PAUSE,
                    checked = s.reNotifyDuringPause,
                    enabled = s.reNotifyMode != ReNotifyMode.OFF,
                ) { on -> onUpdateSettings { it.copy(reNotifyDuringPause = on) } }
                HorizontalDivider()
                Text(
                    "一時停止中の移動確認",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold,
                )
                SettingSwitchRow(
                    title = "一時停止中の移動を確認する",
                    description = SettingsDescriptions.PAUSE_MOVEMENT_CHECK,
                    checked = s.pauseMovementCheckEnabled,
                ) { on -> onUpdateSettings { it.copy(pauseMovementCheckEnabled = on) } }
                SettingSwitchRow(
                    title = "確認間隔をリマインダ通知と同期する",
                    description = SettingsDescriptions.PAUSE_MOVEMENT_SYNC,
                    checked = s.pauseMovementCheckSyncWithReminder,
                    enabled = s.pauseMovementCheckEnabled,
                ) { on ->
                    onUpdateSettings { it.copy(pauseMovementCheckSyncWithReminder = on) }
                }
                if (s.pauseMovementCheckSyncWithReminder) {
                    Text(
                        "現在の確認間隔: リマインダ通知と同期" +
                            "（${SettingsDescriptions.formatSeconds(s.reNotifyFixedSecondsResolved())}）",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                IntField(
                    title = "移動確認の間隔",
                    description = SettingsDescriptions.PAUSE_MOVEMENT_INTERVAL,
                    value = s.pauseMovementCheckIntervalSeconds,
                    presets = PresetCatalog.pauseMovementCheckIntervalSeconds,
                    format = { SettingsDescriptions.formatSeconds(it) },
                    range = 1..7200,
                    enabled = s.pauseMovementCheckEnabled &&
                        !s.pauseMovementCheckSyncWithReminder,
                ) { v ->
                    onUpdateSettings {
                        it.copy(pauseMovementCheckIntervalSeconds = v.coerceIn(1, 7200))
                    }
                }
                IntField(
                    title = "移動とみなす距離",
                    description = SettingsDescriptions.PAUSE_MOVEMENT_THRESHOLD,
                    value = s.pauseMovementThresholdMeters,
                    presets = PresetCatalog.pauseMovementThresholdMeters,
                    format = { "${it}m" },
                    range = 10..5000,
                    enabled = s.pauseMovementCheckEnabled,
                ) { v ->
                    onUpdateSettings {
                        it.copy(pauseMovementThresholdMeters = v.coerceIn(10, 5000))
                    }
                }
                SettingSwitchRow(
                    title = "移動を検知したら自動で再開する",
                    description = SettingsDescriptions.PAUSE_MOVEMENT_AUTO_RESUME,
                    checked = s.pauseMovementAutoResume,
                    enabled = s.pauseMovementCheckEnabled,
                ) { on -> onUpdateSettings { it.copy(pauseMovementAutoResume = on) } }
                HorizontalDivider()
                // Cooldown lives here, but stays independent of the
                // reminder interval above (no linkage).
                IntField(
                    title = "同一駅通知クールダウン",
                    description = SettingsDescriptions.RENOTIFY_COOLDOWN,
                    value = s.reNotifyCooldownMinutes,
                    presets = PresetCatalog.reNotifyCooldownMinutes,
                    format = { if (it == 0) "常に" else "${it}分" },
                    range = 0..1440,
                ) { v -> onUpdateSettings { it.copy(reNotifyCooldownMinutes = v) } }
            }

            SettingsDetail.MAP_COLORS -> DetailScaffold(
                title = "地図の色設定",
                onBack = { detailName = SettingsDetail.NONE.name },
            ) {
                Text("駅アイコンの色", style = MaterialTheme.typography.titleSmall)
                StationPinColorModeSelector(
                    currentMode = s.stationPinColorMode,
                    outlineEnabled = s.stationPinAttrAccessOutlineEnabled,
                    attrDataAvailable = uiState.ekimemoAttrAvailable,
                    onModeSelected = { mode ->
                        onUpdateSettings { it.copy(stationPinColorMode = mode) }
                    },
                    onOutlineEnabledChange = { on ->
                        onUpdateSettings { it.copy(stationPinAttrAccessOutlineEnabled = on) }
                    },
                    onRefetchAttrData = onRefetchStationDataForAttr,
                )
                HorizontalDivider()
                Text("アクセス済みエリアの塗り", style = MaterialTheme.typography.titleSmall)
                SettingSwitchRow(
                    title = "アクセス済みエリアを塗る",
                    description = SettingsDescriptions.VORONOI_ACCESSED_FILL,
                    checked = s.voronoiAccessedFillEnabled,
                ) { on -> onUpdateSettings { it.copy(voronoiAccessedFillEnabled = on) } }
                AccessedFillColorSelector(
                    colorHex = s.voronoiAccessedFillColorHex,
                    opacityPercent = s.voronoiAccessedFillOpacityPercent,
                    onColorChange = { hex ->
                        onUpdateSettings { it.copy(voronoiAccessedFillColorHex = hex) }
                    },
                    onOpacityChange = { opacityPercent ->
                        onUpdateSettings {
                            it.copy(voronoiAccessedFillOpacityPercent = opacityPercent)
                        }
                    },
                    enabled = s.voronoiAccessedFillEnabled,
                )
                HorizontalDivider()
                Text("ボロノイ境界", style = MaterialTheme.typography.titleSmall)
                Text(
                    SettingsDescriptions.VORONOI_DUAL,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                SettingSwitchRow(
                    title = "駅メモ仕様の境界を表示",
                    checked = s.voronoiShowGameSpec,
                ) { on ->
                    onUpdateSettings {
                        it.copy(
                            voronoiShowGameSpec = on,
                            showVoronoi = on || it.voronoiShowRealDistance,
                        )
                    }
                }
                VoronoiBoundaryColorField(
                    title = "駅メモ仕様の境界色",
                    colorHex = s.voronoiGameColorHex,
                    enabled = s.voronoiShowGameSpec,
                ) { hex -> onUpdateSettings { it.copy(voronoiGameColorHex = hex) } }
                SettingSwitchRow(
                    title = "実距離の境界を表示",
                    checked = s.voronoiShowRealDistance,
                ) { on ->
                    onUpdateSettings {
                        it.copy(
                            voronoiShowRealDistance = on,
                            showVoronoi = on || it.voronoiShowGameSpec,
                        )
                    }
                }
                VoronoiBoundaryColorField(
                    title = "実距離の境界色",
                    colorHex = s.voronoiRealColorHex,
                    enabled = s.voronoiShowRealDistance,
                ) { hex -> onUpdateSettings { it.copy(voronoiRealColorHex = hex) } }
                if (s.distanceMode == DistanceMode.GEODESIC_VINCENTY) {
                    Text(
                        text = SettingsRules.NOTE_GEODESIC_VORONOI,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.secondary,
                    )
                }
            }

            SettingsDetail.STYLE_URLS -> DetailScaffold(
                title = "地図スタイルURL",
                onBack = { detailName = SettingsDetail.NONE.name },
            ) {
                Text(
                    SettingsDescriptions.STYLE_URL,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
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
            }

            SettingsDetail.BANNER -> DetailScaffold(
                title = "通知バナーの詳細",
                onBack = { detailName = SettingsDetail.NONE.name },
            ) {
                SettingSwitchRow(
                    title = "通知バナーオーバーレイ",
                    description = SettingsDescriptions.BANNER_OVERLAY,
                    checked = s.bannerOverlayEnabled,
                ) { on -> onUpdateSettings { it.copy(bannerOverlayEnabled = on) } }
                IntField(
                    title = "通知バナー表示時間",
                    description = SettingsDescriptions.BANNER_DURATION,
                    value = s.bannerDurationSec,
                    presets = PresetCatalog.bannerDurationSec,
                    format = { "${it}秒" },
                    range = 1..15,
                    enabled = s.bannerOverlayEnabled,
                ) { v -> onUpdateSettings { it.copy(bannerDurationSec = v) } }
                IntField(
                    title = "バナー背景の不透明度",
                    description = SettingsDescriptions.BANNER_ALPHA,
                    value = s.bannerBackgroundAlphaPercent.coerceIn(20, 100),
                    presets = listOf(20, 40, 60, 80, 90, 100),
                    format = { "${it}%" },
                    range = 20..100,
                    enabled = s.bannerOverlayEnabled,
                ) { v ->
                    onUpdateSettings {
                        it.copy(bannerBackgroundAlphaPercent = v.coerceIn(20, 100))
                    }
                }
                IntField(
                    title = "バナーの幅",
                    description = SettingsDescriptions.BANNER_WIDTH,
                    value = s.bannerWidthPercent.coerceIn(50, 100),
                    presets = listOf(50, 60, 70, 80, 90, 100),
                    format = { "${it}%" },
                    range = 50..100,
                    enabled = s.bannerOverlayEnabled,
                ) { v ->
                    onUpdateSettings {
                        it.copy(bannerWidthPercent = v.coerceIn(50, 100))
                    }
                }
                BannerBackgroundField(
                    colorHex = s.bannerBackgroundColorHex,
                    alphaPercent = s.bannerBackgroundAlphaPercent.coerceIn(20, 100),
                    widthPercent = s.bannerWidthPercent.coerceIn(50, 100),
                    enabled = s.bannerOverlayEnabled,
                    onColorChange = { hex ->
                        onUpdateSettings { it.copy(bannerBackgroundColorHex = hex) }
                    },
                )
            }

            SettingsDetail.VIBRATION -> DetailScaffold(
                title = "バイブレーション",
                onBack = { detailName = SettingsDetail.NONE.name },
            ) {
                VibrationSettingsContent(
                    settings = s,
                    onUpdateSettings = onUpdateSettings,
                )
            }

            SettingsDetail.SUPPRESS_PACKAGES -> DetailScaffold(
                title = "抑止パッケージ管理",
                onBack = { detailName = SettingsDetail.NONE.name },
            ) {
                Text(
                    SettingsDescriptions.SUPPRESS_PACKAGES,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                OutlinedButton(onClick = onOpenUsageAccessSettings) {
                    Text("使用状況へのアクセス設定")
                }
                Row(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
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
                if (s.targetAppPackages.isEmpty()) {
                    Text(
                        "登録されているパッケージはありません。",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                s.targetAppPackages.sorted().forEach { pkg ->
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(pkg, style = MaterialTheme.typography.bodySmall, modifier = Modifier.weight(1f))
                        TextButton(onClick = {
                            onUpdateSettings { it.copy(targetAppPackages = it.targetAppPackages - pkg) }
                        }) { Text("削除") }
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

@Composable
private fun SettingsCategoryList(
    listState: LazyListState,
    expandedStates: MutableMap<String, Boolean>,
    uiState: SettingsUiState,
    advanced: AdvancedSettingsAvailability,
    onUpdateSettings: ((AppSettings) -> AppSettings) -> Unit,
    onUpdateStationDb: (forceIncludeExtra: Boolean?) -> Unit,
    onOpenOverlaySettings: () -> Unit,
    onOpenUsageAccessSettings: () -> Unit,
    onTestTtsSpeak: () -> Unit,
    onReopenOnboarding: () -> Unit,
    onDismissDbMessage: () -> Unit,
    onDismissSettingsMessage: () -> Unit,
    onOpenDetail: (SettingsDetail) -> Unit,
    onRequestExtraEnable: () -> Unit,
    onRequestExtraDisable: () -> Unit,
) {
    val s = uiState.settings
    val extraCount = uiState.metadata?.extraStationCount ?: 0

    LazyColumn(
        state = listState,
        modifier = Modifier
            .fillMaxSize()
            .statusBarsPadding()
            .padding(horizontal = 16.dp, vertical = 16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        uiState.settingsStatusMessage?.let { msg ->
            item {
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(24.dp),
                ) {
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

        // 1. Location & auto-record (nothing expanded initially)
        item {
            AccordionSectionCard(
                title = "測位・自動記録",
                iconRes = R.drawable.ic_settings_location,
                expandedStates = expandedStates,
                summary = SettingsDescriptions.summaryLocation(s),
                initiallyExpanded = false,
            ) {
                IntervalField(
                    title = "測位間隔",
                    description = SettingsDescriptions.MIN_INTERVAL,
                    valueMs = s.minIntervalMs,
                    presetsMs = PresetCatalog.minIntervalMs,
                    customRangeMs = 200f..300_000f,
                    sliderRangeMs = 200f..60_000f,
                    logScale = true,
                ) { v -> onUpdateSettings { it.copy(minIntervalMs = v) } }
                if (SettingsRules.shouldShowSubSecondNote(s.minIntervalMs)) {
                    Text(
                        text = SettingsRules.NOTE_SUB_SECOND_INTERVAL,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.secondary,
                    )
                }
                SettingSwitchRow(
                    title = "自動アクセス記録",
                    description = SettingsDescriptions.AUTO_FILL,
                    checked = s.autoFillEnabled,
                ) { on -> onUpdateSettings { it.copy(autoFillEnabled = on) } }
                SettingSwitchRow(
                    title = "急激な位置変化（ワープ）も記録する",
                    description = SettingsDescriptions.AUTO_FILL_WARP,
                    checked = s.autoFillAllowWarp,
                    enabled = s.autoFillEnabled,
                ) { on -> onUpdateSettings { it.copy(autoFillAllowWarp = on) } }
                // Threshold group: two stepped sliders, independent values.
                Surface(
                    shape = RoundedCornerShape(18.dp),
                    color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(
                        modifier = Modifier.padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Text(
                            "測位のしきい値",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.Bold,
                        )
                        FloatField(
                            title = "最小移動距離",
                            description = SettingsDescriptions.MIN_DISTANCE,
                            value = s.minDistanceMeters,
                            presets = PresetCatalog.minDistanceMeters,
                            format = { SettingsValueFormat.formatMeters(it) },
                            range = 0f..100f,
                        ) { v -> onUpdateSettings { it.copy(minDistanceMeters = v) } }
                        FloatField(
                            title = "自動記録する最大測位誤差",
                            description = SettingsDescriptions.AUTO_FILL_MAX_ACCURACY,
                            value = s.autoFillMaxAccuracyMeters,
                            presets = PresetCatalog.autoFillMaxAccuracyMeters,
                            format = { SettingsValueFormat.formatMeters(it) },
                            range = 10f..1_000f,
                            // Warp recording bypasses the accuracy gate;
                            // the value itself is kept untouched.
                            enabled = s.autoFillEnabled && !s.autoFillAllowWarp,
                        ) { v -> onUpdateSettings { it.copy(autoFillMaxAccuracyMeters = v) } }
                        if (s.autoFillAllowWarp) {
                            Text(
                                "ワープ記録が有効なため、この設定は使われません",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
            }
        }

        // 2. Track log
        item {
            AccordionSectionCard(
                title = "移動記録",
                iconRes = R.drawable.ic_settings_route,
                expandedStates = expandedStates,
                summary = SettingsDescriptions.summaryTrackLog(s),
                initiallyExpanded = false,
            ) {
                SettingSwitchRow(
                    title = "移動記録（GPSログ）",
                    description = SettingsDescriptions.TRACK_LOG,
                    checked = s.trackLogEnabled,
                ) { on -> onUpdateSettings { it.copy(trackLogEnabled = on) } }
                DetailLinkRow(
                    title = "移動記録の詳細",
                    description = "最小間隔・最小距離・誤差フィルタ・保持日数・上限サイズ",
                ) { onOpenDetail(SettingsDetail.TRACK_LOG) }
            }
        }

        // 3. Nearby stations & calculation
        item {
            AccordionSectionCard(
                title = "周辺駅・計算",
                iconRes = R.drawable.ic_settings_radar,
                expandedStates = expandedStates,
                summary = SettingsDescriptions.summaryNearby(s),
                initiallyExpanded = false,
            ) {
                SettingEnumChipRow(
                    title = "距離計算モード",
                    description = SettingsDescriptions.DISTANCE_MODE,
                    options = listOf(
                        DistanceMode.EKIMEMO_GAME to "駅メモ仕様（既定）",
                        DistanceMode.GEODESIC_VINCENTY to "精密計算（実距離・楕円体）",
                    ),
                    // Legacy SIMPLE_APPROX reads as game spec.
                    selected = s.distanceMode.effective,
                ) { mode -> onUpdateSettings { it.copy(distanceMode = mode) } }
                if (s.distanceMode == DistanceMode.GEODESIC_VINCENTY) {
                    Text(
                        text = SettingsRules.NOTE_GEODESIC_VORONOI,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.secondary,
                    )
                }
                SettingEnumChipRow(
                    title = "周辺駅の抽出方式",
                    description = SettingsDescriptions.NEARBY_LIMIT_TYPE,
                    options = listOf(
                        NearbyLimitType.COUNT to "件数",
                        NearbyLimitType.RADIUS to "半径",
                        NearbyLimitType.BOTH to "件数＋半径",
                    ),
                    selected = s.nearbyLimitType,
                ) { type -> onUpdateSettings { it.copy(nearbyLimitType = type) } }
                IntField(
                    title = "周辺駅抽出数",
                    description = SettingsDescriptions.NEARBY_COUNT,
                    value = s.nearbyStationCount,
                    presets = PresetCatalog.nearbyStationCount,
                    format = { "${it}駅" },
                    range = 3..30,
                    enabled = s.nearbyLimitType != NearbyLimitType.RADIUS,
                ) { v -> onUpdateSettings { it.copy(nearbyStationCount = v) } }
                PresetNumericField(
                    title = "周辺駅抽出半径",
                    description = SettingsDescriptions.NEARBY_RADIUS,
                    value = s.nearbyRadiusKm,
                    presets = PresetCatalog.nearbyRadiusKm,
                    format = { km ->
                        val text = if (km == km.toInt().toDouble()) {
                            km.toInt().toString()
                        } else {
                            "%.1f".format(km)
                        }
                        "${text}km"
                    },
                    customRange = 0.5f..50f,
                    toFloat = { it.toFloat() },
                    fromFloat = { it.toDouble() },
                    parseInput = { it.trim().toDoubleOrNull() },
                    inputText = { it.toString() },
                    inputLabel = "カスタム値（km）",
                    enabled = s.nearbyLimitType != NearbyLimitType.COUNT,
                    snapStep = 0.5f,
                    onValueChange = { v -> onUpdateSettings { it.copy(nearbyRadiusKm = v) } },
                )
            }
        }

        // 4. Map & display
        item {
            AccordionSectionCard(
                title = "地図・表示",
                iconRes = R.drawable.ic_settings_map,
                expandedStates = expandedStates,
                summary = SettingsDescriptions.summaryMap(s),
                initiallyExpanded = false,
            ) {
                SettingEnumChipRow(
                    title = "地図エンジン",
                    description = SettingsDescriptions.MAP_ENGINE,
                    options = uiState.availableEngines.map { engine ->
                        engine to if (engine == MapEngine.MAPLIBRE) "MapLibre" else "Google Maps"
                    },
                    selected = s.mapEngine,
                ) { engine -> onUpdateSettings { it.copy(mapEngine = engine) } }
                SettingEnumChipRow(
                    title = "地図テーマ",
                    description = SettingsDescriptions.MAP_THEME_MODE,
                    options = listOf(
                        MapThemeMode.FOLLOW_APP to "アプリテーマに合わせる",
                        MapThemeMode.LIGHT to "ライト",
                        MapThemeMode.DARK to "ダーク",
                    ),
                    selected = s.mapThemeMode,
                ) { mode -> onUpdateSettings { it.copy(mapThemeMode = mode) } }
                DetailLinkRow(
                    title = "地図スタイルURL",
                    description = if (s.mapEngine == MapEngine.MAPLIBRE) {
                        SettingsDescriptions.STYLE_URL
                    } else {
                        "Google Maps使用中は無効です。"
                    },
                    enabled = s.mapEngine == MapEngine.MAPLIBRE,
                ) { onOpenDetail(SettingsDetail.STYLE_URLS) }
                DetailLinkRow(
                    title = "駅アイコンの色・エリアの塗り",
                    description = SettingsDescriptions.STATION_PIN_COLOR,
                ) { onOpenDetail(SettingsDetail.MAP_COLORS) }
                SettingSwitchRow(
                    title = "鉄道路線を表示",
                    description = SettingsDescriptions.SHOW_LINES,
                    checked = s.showLinePolylines,
                ) { on -> onUpdateSettings { it.copy(showLinePolylines = on) } }
                SettingSwitchRow(
                    title = "ボロノイ境界（駅メモ仕様）を表示",
                    description = SettingsDescriptions.SHOW_VORONOI,
                    checked = s.voronoiShowGameSpec,
                ) { on ->
                    onUpdateSettings {
                        it.copy(
                            voronoiShowGameSpec = on,
                            showVoronoi = on || it.voronoiShowRealDistance,
                        )
                    }
                }
                SettingSwitchRow(
                    title = "ボロノイ境界（実距離）を表示",
                    description = SettingsDescriptions.VORONOI_DUAL,
                    checked = s.voronoiShowRealDistance,
                ) { on ->
                    onUpdateSettings {
                        it.copy(
                            voronoiShowRealDistance = on,
                            showVoronoi = on || it.voronoiShowGameSpec,
                        )
                    }
                }
                SettingSwitchRow(
                    title = "アクセス済みエリアを塗る",
                    description = SettingsDescriptions.VORONOI_ACCESSED_FILL,
                    checked = s.voronoiAccessedFillEnabled,
                ) { on -> onUpdateSettings { it.copy(voronoiAccessedFillEnabled = on) } }
                SettingSwitchRow(
                    title = "距離サークル（同心円）を表示",
                    description = SettingsDescriptions.DISTANCE_CIRCLES,
                    checked = s.showRadarCircles,
                ) { on -> onUpdateSettings { it.copy(showRadarCircles = on) } }
                IntField(
                    title = "サークル基準間隔",
                    description = SettingsDescriptions.DISTANCE_CIRCLE_INTERVAL,
                    value = s.distanceCircleIntervalMeters,
                    presets = PresetCatalog.distanceCircleIntervalMeters,
                    format = { "${it}m" },
                    range = AppSettings.MIN_CIRCLE_INTERVAL_METERS..AppSettings.MAX_CIRCLE_INTERVAL_METERS,
                    enabled = s.showRadarCircles,
                ) { v -> onUpdateSettings { it.copy(distanceCircleIntervalMeters = v) } }
                IntField(
                    title = "サークル個数",
                    description = SettingsDescriptions.DISTANCE_CIRCLE_COUNT,
                    value = s.distanceCircleCount,
                    presets = PresetCatalog.distanceCircleCount,
                    format = { "${it}個" },
                    range = AppSettings.MIN_CIRCLE_COUNT..AppSettings.MAX_CIRCLE_COUNT,
                    enabled = s.showRadarCircles,
                ) { v -> onUpdateSettings { it.copy(distanceCircleCount = v) } }
                SettingSwitchRow(
                    title = "測位中は画面を常時ONにする",
                    description = SettingsDescriptions.KEEP_SCREEN_ON,
                    checked = s.keepScreenOnWhileTracking,
                ) { on -> onUpdateSettings { it.copy(keepScreenOnWhileTracking = on) } }
            }
        }

        // 5. Layout & appearance (UX round 4; theme/zoom/fullscreen-auto
        // moved here from map & display, top-bar settings consolidated)
        item {
            AccordionSectionCard(
                title = "レイアウト・外観",
                iconRes = R.drawable.ic_settings_map,
                expandedStates = expandedStates,
                summary = SettingsDescriptions.summaryLayout(s),
                initiallyExpanded = false,
            ) {
                SettingEnumChipRow(
                    title = "アプリテーマ",
                    description = SettingsDescriptions.THEME_MODE,
                    options = listOf(
                        ThemeMode.SYSTEM to "システム",
                        ThemeMode.LIGHT to "ライト",
                        ThemeMode.DARK to "ダーク",
                    ),
                    selected = s.themeMode,
                ) { mode -> onUpdateSettings { it.copy(themeMode = mode) } }
                SettingSwitchRow(
                    title = "ズームボタンを表示",
                    description = SettingsDescriptions.ZOOM_BUTTONS,
                    checked = s.zoomButtonsVisible,
                ) { on -> onUpdateSettings { it.copy(zoomButtonsVisible = on) } }
                SettingSwitchRow(
                    title = "マルチウィンドウ時に自動でフルスクリーン",
                    description = SettingsDescriptions.FULLSCREEN_AUTO,
                    checked = s.fullscreenAutoInMultiWindow,
                ) { on -> onUpdateSettings { it.copy(fullscreenAutoInMultiWindow = on) } }
                HorizontalDivider()
                Text(
                    "ナビゲーションバー",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold,
                )
                IntField(
                    title = "ナビバーの高さ",
                    description = SettingsDescriptions.NAV_BAR_HEIGHT,
                    value = s.navigationBarHeightDp,
                    presets = PresetCatalog.navigationBarHeightDp,
                    format = { "${it}dp" },
                    range = 36..80,
                ) { v ->
                    onUpdateSettings { it.copy(navigationBarHeightDp = v.coerceIn(36, 80)) }
                }
                SettingSwitchRow(
                    title = "ナビバーのラベルを表示",
                    description = SettingsDescriptions.NAV_BAR_LABELS,
                    checked = s.navigationBarShowLabels,
                ) { on -> onUpdateSettings { it.copy(navigationBarShowLabels = on) } }
                HorizontalDivider()
                Text(
                    "上部バー",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold,
                )
                TopBarBackgroundField(
                    colorHex = s.topBarBackgroundColorHex,
                    opacityPercent = s.topBarOpacityPercent,
                    onColorChange = { hex ->
                        onUpdateSettings { it.copy(topBarBackgroundColorHex = hex) }
                    },
                )
                IntField(
                    title = "上部バーの不透明度",
                    description = SettingsDescriptions.TOP_BAR,
                    value = s.topBarOpacityPercent,
                    presets = PresetCatalog.topBarOpacityPercent,
                    format = { "${it}%" },
                    range = 0..100,
                ) { v ->
                    onUpdateSettings { it.copy(topBarOpacityPercent = v.coerceIn(0, 100)) }
                }
            }
        }

        // 6. Notifications & suppression
        item {
            AccordionSectionCard(
                title = "通知・抑止",
                iconRes = R.drawable.ic_settings_bell,
                expandedStates = expandedStates,
                summary = SettingsDescriptions.summaryNotifications(s),
                initiallyExpanded = false,
            ) {
                DetailLinkRow(
                    title = "最寄駅のリマインダ通知",
                    description = SettingsDescriptions.RENOTIFY,
                ) { onOpenDetail(SettingsDetail.RENOTIFY) }
                SettingSwitchRow(
                    title = "アクセス済み駅の通知音を変える",
                    description = SettingsDescriptions.DISTINCT_ACCESS_SOUND,
                    checked = s.distinctAccessNotification,
                ) { on -> onUpdateSettings { it.copy(distinctAccessNotification = on) } }
                IntField(
                    title = "指定駅接近の既定半径",
                    description = SettingsDescriptions.DEFAULT_TARGET_RADIUS,
                    value = s.defaultTargetRadiusMeters,
                    presets = PresetCatalog.defaultTargetRadiusMeters,
                    format = { "${it}m" },
                    range = 50..2000,
                ) { v -> onUpdateSettings { it.copy(defaultTargetRadiusMeters = v) } }
                DetailLinkRow(
                    title = "バイブレーション",
                    description = SettingsDescriptions.VIBRATION,
                ) { onOpenDetail(SettingsDetail.VIBRATION) }
                HorizontalDivider()
                SettingSwitchRow(
                    title = "対象アプリ起動中は音・バイブ・読み上げを抑止",
                    description = SettingsDescriptions.SUPPRESS_FOREGROUND,
                    checked = s.suppressWhenTargetAppForeground,
                ) { on -> onUpdateSettings { it.copy(suppressWhenTargetAppForeground = on) } }
                DetailLinkRow(
                    title = "抑止パッケージ管理",
                    description = SettingsDescriptions.SUPPRESS_PACKAGES,
                ) { onOpenDetail(SettingsDetail.SUPPRESS_PACKAGES) }
                OutlinedButton(onClick = onOpenUsageAccessSettings) {
                    Text("使用状況へのアクセス設定")
                }
            }
        }

        // 6. TTS
        item {
            AccordionSectionCard(
                title = "読み上げ",
                iconRes = R.drawable.ic_settings_speaker,
                expandedStates = expandedStates,
                summary = SettingsDescriptions.summaryTts(s),
                initiallyExpanded = false,
            ) {
                SettingSwitchRow(
                    title = "音声読み上げ（TTS）",
                    description = SettingsDescriptions.TTS,
                    checked = s.ttsEnabled,
                ) { on -> onUpdateSettings { it.copy(ttsEnabled = on) } }
                SettingEnumChipRow(
                    title = "読み上げ対象",
                    description = SettingsDescriptions.TTS_TARGET_FILTER,
                    options = listOf(
                        TtsTargetFilter.ALL to "全駅",
                        TtsTargetFilter.UNACCESSED_ONLY to "未アクセス",
                        TtsTargetFilter.TARGET_ONLY to "指定駅のみ",
                    ),
                    selected = s.ttsTargetFilter,
                    enabled = s.ttsEnabled,
                ) { filter -> onUpdateSettings { it.copy(ttsTargetFilter = filter) } }
                SettingSwitchRow(
                    title = "指定駅接近は常に読み上げ",
                    description = SettingsDescriptions.TTS_ALWAYS_TARGET,
                    checked = s.ttsAlwaysReadTargetAlert,
                    enabled = s.ttsEnabled,
                ) { on -> onUpdateSettings { it.copy(ttsAlwaysReadTargetAlert = on) } }
                SettingSwitchRow(
                    title = "読み仮名で読み上げ",
                    description = SettingsDescriptions.TTS_PREFER_KANA,
                    checked = s.ttsPreferKana,
                    enabled = s.ttsEnabled,
                ) { on -> onUpdateSettings { it.copy(ttsPreferKana = on) } }
                FloatField(
                    title = "読み上げ速度",
                    description = SettingsDescriptions.TTS_SPEECH_RATE,
                    value = s.ttsSpeechRate,
                    presets = PresetCatalog.ttsSpeechRate,
                    format = { "${"%.2f".format(it).trimEnd('0').trimEnd('.')}倍" },
                    range = 0.5f..2.0f,
                    snapStep = 0.05f,
                    enabled = s.ttsEnabled,
                ) { v -> onUpdateSettings { it.copy(ttsSpeechRate = v) } }
                OutlinedButton(onClick = onTestTtsSpeak) { Text("音声読み上げテスト") }
            }
        }

        // 7. Overlay
        item {
            AccordionSectionCard(
                title = "オーバーレイ",
                iconRes = R.drawable.ic_settings_overlay,
                expandedStates = expandedStates,
                summary = SettingsDescriptions.summaryOverlay(s),
                initiallyExpanded = false,
            ) {
                Text(
                    text = if (uiState.canDrawOverlays) {
                        "オーバーレイ権限: 許可済み"
                    } else {
                        "オーバーレイ権限: 未許可（バナーのみ使用不可／通常通知へ自動代替なし）"
                    },
                    style = MaterialTheme.typography.bodySmall,
                )
                Text(
                    SettingsDescriptions.OVERLAY_PERMISSION,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                OutlinedButton(onClick = onOpenOverlaySettings) { Text("オーバーレイ権限を開く") }
                SettingSwitchRow(
                    title = "通知バナーオーバーレイ",
                    description = SettingsDescriptions.BANNER_OVERLAY,
                    checked = s.bannerOverlayEnabled,
                ) { on -> onUpdateSettings { it.copy(bannerOverlayEnabled = on) } }
                DetailLinkRow(
                    title = "通知バナーの詳細",
                    description = SettingsDescriptions.BANNER_DETAIL,
                ) { onOpenDetail(SettingsDetail.BANNER) }
                // Mini HUD is not available yet: greyed out as a whole.
                Column(modifier = Modifier.alpha(0.5f)) {
                    SettingSwitchRow(
                        title = "常駐ミニHUDオーバーレイ",
                        description = SettingsDescriptions.MINI_HUD,
                        checked = false,
                        enabled = false,
                    ) { }
                    Text(
                        "今後のアップデートで対応予定です。",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                FloatField(
                    title = "ミニHUD不透明度",
                    description = SettingsDescriptions.MINI_HUD_ALPHA,
                    value = s.miniHudAlpha,
                    presets = PresetCatalog.miniHudAlpha,
                    format = { SettingsValueFormat.formatPercent(it) },
                    range = 0.3f..1.0f,
                    snapStep = 0.01f,
                    enabled = false,
                ) { v -> onUpdateSettings { it.copy(miniHudAlpha = v) } }
                SettingEnumChipRow(
                    title = "ミニHUDタップ時の動作",
                    description = SettingsDescriptions.MINI_HUD_TAP_ACTION,
                    options = listOf(
                        MiniHudTapAction.OPEN_APP to "アプリ起動",
                        MiniHudTapAction.EXPAND_RADAR to "簡易ミニマップ",
                        MiniHudTapAction.EXPAND_MAPLIBRE to "地図展開",
                    ),
                    selected = s.miniHudTapAction,
                    enabled = false,
                ) { action -> onUpdateSettings { it.copy(miniHudTapAction = action) } }
            }
        }

        // 8. Station data (+ advanced subgroup)
        item {
            AccordionSectionCard(
                title = "駅データ",
                iconRes = R.drawable.ic_settings_database,
                expandedStates = expandedStates,
                summary = SettingsDescriptions.summaryStationData(uiState.metadata?.versionTag),
                initiallyExpanded = false,
            ) {
                val meta = uiState.metadata
                Text(
                    text = if (meta != null) {
                        "現行版: ${meta.versionTag}（駅 ${meta.stationCount} / 拡張 ${meta.extraStationCount} / 路線 ${meta.lineCount}）"
                    } else {
                        "現行版: 読み込み中"
                    },
                    style = MaterialTheme.typography.bodySmall,
                )
                Text(
                    SettingsDescriptions.STATION_DB_UPDATE,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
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
                HorizontalDivider()
                Text("高度な設定", style = MaterialTheme.typography.titleSmall)
                Column(modifier = Modifier.alpha(if (advanced.archivedEnabled) 1f else 0.5f)) {
                    SettingSwitchRow(
                        title = SettingsRules.TITLE_SHOW_ARCHIVED,
                        description = SettingsRules.DESC_SHOW_ARCHIVED,
                        checked = s.showArchivedAccessedStations && advanced.archivedEnabled,
                        enabled = advanced.archivedEnabled,
                    ) { on -> onUpdateSettings { it.copy(showArchivedAccessedStations = on) } }
                    Text(advanced.archivedStatusText, style = MaterialTheme.typography.labelSmall)
                }
                SettingSwitchRow(
                    title = SettingsRules.TITLE_INCLUDE_EXTRA,
                    description = SettingsRules.DESC_INCLUDE_EXTRA,
                    checked = s.includeExtraDataset,
                    enabled = !uiState.isUpdatingDb,
                ) { checked ->
                    if (checked) onRequestExtraEnable() else onRequestExtraDisable()
                }
                Column(modifier = Modifier.alpha(if (advanced.extraDisplayEnabled) 1f else 0.5f)) {
                    SettingSwitchRow(
                        title = SettingsRules.TITLE_SHOW_EXTRA_CLOSED,
                        description = SettingsRules.DESC_SHOW_EXTRA_CLOSED,
                        checked = s.showExtraClosedStations && advanced.extraDisplayEnabled,
                        enabled = advanced.extraDisplayEnabled,
                    ) { on -> onUpdateSettings { it.copy(showExtraClosedStations = on) } }
                }
            }
        }

        // 9. Privilege (privileged variants only; placeholder until Phase 5)
        if (uiState.privilegeSupported) {
            item {
                AccordionSectionCard(
                    title = "特権管理",
                    iconRes = R.drawable.ic_settings_shield,
                    expandedStates = expandedStates,
                    summary = uiState.privilegeBackendName,
                    initiallyExpanded = false,
                ) {
                    Text(
                        "バックエンド: ${uiState.privilegeBackendName}（次フェーズで実装予定）",
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
            }
        }

        // 10. App update (direct variants only; placeholder until Phase 5)
        if (uiState.updaterSupported) {
            item {
                AccordionSectionCard(
                    title = "アプリ更新",
                    iconRes = R.drawable.ic_settings_update,
                    expandedStates = expandedStates,
                    summary = uiState.updaterChannelName,
                    initiallyExpanded = false,
                ) {
                    Text(
                        "配布チャネル: ${uiState.updaterChannelName}（次フェーズで実装予定）",
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
            }
        }

        // 11. Credits & privacy
        item {
            AccordionSectionCard(
                title = "クレジット・プライバシー",
                iconRes = R.drawable.ic_settings_info,
                expandedStates = expandedStates,
                summary = "CC BY-SA 4.0",
                initiallyExpanded = false,
            ) {
                Text(
                    text = SettingsRules.buildLicenseCreditsText(
                        includesExtra = s.includeExtraDataset || extraCount > 0,
                    ),
                    style = MaterialTheme.typography.bodySmall,
                )
                OutlinedButton(onClick = onReopenOnboarding) {
                    Text("初回権限ガイドを再表示")
                }
            }
        }
    }
}

/**
 * Stellar-style category card: large rounded corners, a blue icon chip
 * on the left, bold title + summary, and a chevron on the right.
 * Expansion state lives in [expandedStates] (hoisted by the caller) so
 * it survives trips to detail screens.
 */
@Composable
private fun AccordionSectionCard(
    title: String,
    iconRes: Int,
    expandedStates: MutableMap<String, Boolean>,
    summary: String,
    initiallyExpanded: Boolean,
    content: @Composable ColumnScope.() -> Unit,
) {
    val expanded = expandedStates[title] ?: initiallyExpanded
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(24.dp),
    ) {
        Column(
            modifier = Modifier.padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { expandedStates[title] = !expanded },
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(
                    modifier = Modifier
                        .size(48.dp)
                        .clip(RoundedCornerShape(14.dp))
                        .background(MaterialTheme.colorScheme.primary),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        painter = painterResource(iconRes),
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onPrimary,
                        modifier = Modifier.size(26.dp),
                    )
                }
                Spacer(modifier = Modifier.width(16.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        title,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                    )
                    Text(
                        summary,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Icon(
                    painter = painterResource(R.drawable.ic_settings_chevron_down),
                    contentDescription = if (expanded) "閉じる" else "開く",
                    modifier = Modifier
                        .size(28.dp)
                        .rotate(if (expanded) 180f else 0f),
                )
            }
            if (expanded) {
                content()
            }
        }
    }
}

/** Link row to a detail screen: title + description, chevron only. */
@Composable
private fun DetailLinkRow(
    title: String,
    description: String? = null,
    enabled: Boolean = true,
    onClick: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 56.dp)
            .alpha(if (enabled) 1f else 0.5f)
            .clickable(enabled = enabled) { onClick() },
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                title,
                style = MaterialTheme.typography.bodyLarge,
                fontWeight = FontWeight.SemiBold,
            )
            if (description != null) {
                Text(
                    description,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        Icon(
            painter = painterResource(R.drawable.ic_settings_chevron_right),
            contentDescription = null,
            modifier = Modifier.size(24.dp),
        )
    }
}

@Composable
private fun DetailScaffold(
    title: String,
    onBack: () -> Unit,
    content: @Composable ColumnScope.() -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .statusBarsPadding()
            .padding(horizontal = 20.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onBack) {
                Icon(
                    painter = painterResource(R.drawable.ic_settings_arrow_back),
                    contentDescription = "戻る",
                )
            }
            Text(
                title,
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.Bold,
            )
        }
        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            content()
        }
    }
}

@Composable
private fun IntField(
    title: String,
    description: String,
    value: Int,
    presets: List<Int>,
    format: (Int) -> String,
    range: IntRange,
    enabled: Boolean = true,
    allowUnlimited: Boolean = false,
    onValueChange: (Int) -> Unit,
) {
    PresetNumericField(
        title = title,
        description = description,
        value = value,
        presets = presets,
        format = format,
        customRange = range.first.toFloat()..range.last.toFloat(),
        toFloat = { it.toFloat() },
        fromFloat = { it.roundToInt() },
        parseInput = { it.trim().toIntOrNull() },
        inputText = { it.toString() },
        inputLabel = "カスタム値",
        enabled = enabled,
        snapStep = 1f,
        allowOutOfRange = { allowUnlimited && it == -1 },
        onValueChange = onValueChange,
    )
}

@Composable
private fun FloatField(
    title: String,
    description: String,
    value: Float,
    presets: List<Float>,
    format: (Float) -> String,
    range: ClosedFloatingPointRange<Float>,
    snapStep: Float = 1f,
    enabled: Boolean = true,
    onValueChange: (Float) -> Unit,
) {
    PresetNumericField(
        title = title,
        description = description,
        value = value,
        presets = presets,
        format = format,
        customRange = range,
        toFloat = { it },
        fromFloat = { it },
        parseInput = { it.trim().toFloatOrNull() },
        inputText = { v ->
            if (v == v.toInt().toFloat()) {
                v.toInt().toString()
            } else {
                "%.2f".format(v).trimEnd('0').trimEnd('.')
            }
        },
        inputLabel = "カスタム値",
        enabled = enabled,
        snapStep = snapStep,
        onValueChange = onValueChange,
    )
}

/**
 * Interval field displayed and entered in seconds (never ms). The
 * slider covers the practical range; larger values up to the custom
 * range remain reachable through numeric input.
 */
@Composable
private fun IntervalField(
    title: String,
    description: String,
    valueMs: Long,
    presetsMs: List<Long>,
    customRangeMs: ClosedFloatingPointRange<Float>,
    sliderRangeMs: ClosedFloatingPointRange<Float>,
    logScale: Boolean = false,
    enabled: Boolean = true,
    onValueChange: (Long) -> Unit,
) {
    PresetNumericField(
        title = title,
        description = description,
        value = valueMs,
        presets = presetsMs,
        format = { SettingsValueFormat.formatIntervalMs(it) },
        customRange = customRangeMs,
        sliderRange = sliderRangeMs,
        logScale = logScale,
        toFloat = { it.toFloat() },
        fromFloat = { (it / 50f).roundToInt() * 50L },
        parseInput = { SettingsValueFormat.parseIntervalSecondsInput(it) },
        inputText = { ms ->
            val seconds = ms / 1000.0
            if (ms % 1000L == 0L) {
                (ms / 1000L).toString()
            } else {
                "%.2f".format(seconds).trimEnd('0').trimEnd('.')
            }
        },
        inputLabel = "カスタム値（秒）",
        enabled = enabled,
        snapStep = 50f,
        onValueChange = onValueChange,
    )
}

/**
 * Top bar background colour with a mock-bar preview (UX round 4).
 * Unset (null) = theme default; custom colour auto-picks black/white
 * text, matching the bar rendering. Opacity is edited separately and
 * reflected in the preview.
 */
@Composable
private fun TopBarBackgroundField(
    colorHex: String?,
    opacityPercent: Int,
    onColorChange: (String?) -> Unit,
) {
    val customArgb = colorHex?.let { ColorMath.parseHexColor(it) }
    var localArgb by remember(colorHex) {
        mutableStateOf(customArgb ?: 0xFF455A64L)
    }
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text(
            "上部バーの背景色",
            style = MaterialTheme.typography.bodyLarge,
            fontWeight = FontWeight.SemiBold,
        )
        val backgroundColor = customArgb?.let { argbLongToColor(it) }
            ?: MaterialTheme.colorScheme.surface
        val textColor = customArgb?.let {
            argbLongToColor(ColorMath.readableTextColorArgb(it))
        } ?: MaterialTheme.colorScheme.onSurface
        Surface(
            shape = RoundedCornerShape(16.dp),
            color = backgroundColor.copy(
                alpha = opacityPercent.coerceIn(0, 100) / 100f,
            ),
            contentColor = textColor,
            shadowElevation = 4.dp,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Row(
                modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Column {
                    Text(
                        "サンプル駅 / 120m",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold,
                    )
                    Text("測位中 ・ ○○線", style = MaterialTheme.typography.labelSmall)
                }
                Column(horizontalAlignment = Alignment.End) {
                    Text("12:34:56", style = MaterialTheme.typography.labelMedium)
                    Text("測位 12:34:53 (+3秒)", style = MaterialTheme.typography.labelSmall)
                }
            }
        }
        SettingEnumChipRow(
            title = "背景色の指定",
            options = listOf(false to "テーマ既定", true to "色を指定"),
            selected = colorHex != null,
        ) { useCustom ->
            onColorChange(if (useCustom) ColorMath.formatHexColor(localArgb) else null)
        }
        if (colorHex != null) {
            HsvColorPicker(
                colorArgb = localArgb,
                onColorChange = { localArgb = it },
                onColorChangeFinished = {
                    onColorChange(ColorMath.formatHexColor(localArgb))
                },
            )
            TextButton(onClick = { onColorChange(null) }) { Text("既定に戻す") }
        }
    }
}

/**
 * Banner background color: unset (null) = theme default. A mock banner
 * previews the result; text color is auto-picked black/white by
 * [ColorMath.readableTextColorArgb], matching the overlay rendering.
 */
@Composable
private fun BannerBackgroundField(
    colorHex: String?,
    alphaPercent: Int = 100,
    widthPercent: Int = 100,
    enabled: Boolean,
    onColorChange: (String?) -> Unit,
) {
    val customArgb = colorHex?.let { ColorMath.parseHexColor(it) }
    var localArgb by remember(colorHex) {
        mutableStateOf(customArgb ?: 0xFF455A64L)
    }
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .alpha(if (enabled) 1f else 0.5f),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Text(
            "バナー背景色",
            style = MaterialTheme.typography.bodyLarge,
            fontWeight = FontWeight.SemiBold,
        )
        Text(
            SettingsDescriptions.BANNER_BACKGROUND,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )

        // Mock banner preview.
        val backgroundColor = customArgb?.let { argbLongToColor(it) }
            ?: MaterialTheme.colorScheme.surfaceVariant
        val textColor = customArgb?.let {
            argbLongToColor(ColorMath.readableTextColorArgb(it))
        } ?: MaterialTheme.colorScheme.onSurfaceVariant
        // Mock preview reflects background opacity (text stays opaque)
        // and width as a fraction of the screen width.
        Surface(
            shape = RoundedCornerShape(16.dp),
            color = backgroundColor.copy(alpha = alphaPercent.coerceIn(20, 100) / 100f),
            contentColor = textColor,
            shadowElevation = 4.dp,
            modifier = Modifier.fillMaxWidth(widthPercent.coerceIn(50, 100) / 100f),
        ) {
            Row(
                modifier = Modifier.padding(14.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text("○○線", style = MaterialTheme.typography.labelMedium)
                    Text(
                        "サンプル駅",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                    )
                    Text("現在地から 120m", style = MaterialTheme.typography.bodySmall)
                }
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(50))
                        .background(textColor)
                        .padding(horizontal = 10.dp, vertical = 4.dp),
                ) {
                    Text(
                        "未アクセス",
                        style = MaterialTheme.typography.labelSmall,
                        color = backgroundColor,
                    )
                }
            }
        }

        SettingEnumChipRow(
            title = "背景色の指定",
            options = listOf(false to "テーマ既定", true to "色を指定"),
            selected = colorHex != null,
            enabled = enabled,
        ) { useCustom ->
            if (useCustom) {
                onColorChange(ColorMath.formatHexColor(localArgb))
            } else {
                onColorChange(null)
            }
        }
        if (colorHex != null) {
            HsvColorPicker(
                colorArgb = localArgb,
                onColorChange = { localArgb = it },
                enabled = enabled,
                onColorChangeFinished = {
                    onColorChange(ColorMath.formatHexColor(localArgb))
                },
            )
            TextButton(
                onClick = { onColorChange(null) },
                enabled = enabled,
            ) { Text("既定に戻す") }
        }
    }
}

/**
 * Voronoi boundary colour: swatch row that expands the shared HSV
 * picker inline. Persists on gesture finish only.
 */
@Composable
private fun VoronoiBoundaryColorField(
    title: String,
    colorHex: String,
    enabled: Boolean,
    onColorChange: (String) -> Unit,
) {
    var expanded by remember { mutableStateOf(false) }
    var localArgb by remember(colorHex) {
        mutableStateOf(ColorMath.parseHexColor(colorHex) ?: 0xFF1E88E5L)
    }
    Column(
        modifier = Modifier.fillMaxWidth().alpha(if (enabled) 1f else 0.5f),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clickable(enabled = enabled) { expanded = !expanded }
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
                        .background(argbLongToColor(localArgb)),
                )
                Column {
                    Text(title, style = MaterialTheme.typography.bodyMedium)
                    Text(colorHex, style = MaterialTheme.typography.bodySmall)
                }
            }
            Text(
                if (expanded) "閉じる" else "変更",
                style = MaterialTheme.typography.labelLarge,
            )
        }
        if (expanded && enabled) {
            HsvColorPicker(
                colorArgb = localArgb,
                onColorChange = { localArgb = it },
                onColorChangeFinished = {
                    onColorChange(ColorMath.formatHexColor(localArgb))
                },
            )
        }
    }
}

/**
 * Style URL editor with a local draft. The draft is only persisted on
 * explicit apply, after https validation, so half-typed URLs never
 * reach the map or DataStore.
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
    // Follow external changes (e.g. backup restore) only while not editing.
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

@Preview(showBackground = true)
@Composable
private fun SettingsScreenPreview() {
    MaterialTheme {
        SettingsScreen(
            uiState = SettingsUiState(
                settings = AppSettings(minIntervalMs = 500L),
                metadata = DbMetadata(
                    versionTag = "v20261225",
                    stationCount = 9372,
                    extraStationCount = 0,
                    lineCount = 636,
                    updatedAt = 0L,
                ),
                archivedAccessedCount = 0,
                ekimemoAttrAvailable = false,
            ),
            onUpdateSettings = {}, onUpdateStationDb = {}, onOpenOverlaySettings = {},
            onOpenUsageAccessSettings = {}, onTestTtsSpeak = {}, onReopenOnboarding = {},
            onDismissDbMessage = {},
        )
    }
}
