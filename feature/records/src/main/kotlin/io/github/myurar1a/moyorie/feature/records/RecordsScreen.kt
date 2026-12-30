package io.github.myurar1a.moyorie.feature.records

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Badge
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.PrimaryScrollableTabRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import io.github.myurar1a.moyorie.core.database.backup.BackupRestoreMode
import io.github.myurar1a.moyorie.core.database.backup.CsvColumnMapping
import io.github.myurar1a.moyorie.core.database.backup.CsvResolutionResult
import io.github.myurar1a.moyorie.core.database.user.MonthlyAccessSummary
import io.github.myurar1a.moyorie.core.database.user.StationAccessEntity
import io.github.myurar1a.moyorie.core.model.AccessSource
import io.github.myurar1a.moyorie.core.model.Station
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
fun RecordsScreen(
    uiState: RecordsUiState,
    onOpenStationOnMap: (String) -> Unit,
    onDeleteAccess: (String) -> Unit,
    onSearchQueryChanged: (String) -> Unit,
    onToggleManualAccess: (Station) -> Unit,
    onToggleTarget: (Station) -> Unit,
    onViewTrackSessionOnMap: (String?) -> Unit,
    onDeleteTrackSession: (String) -> Unit,
    onDeleteTrackPoints: () -> Unit,
    onExportJsonClick: () -> Unit,
    onImportJsonClick: (BackupRestoreMode) -> Unit,
    onPickCsvClick: () -> Unit,
    onRunCsvDryRun: (CsvColumnMapping) -> Unit,
    onCommitCsv: (List<CsvResolutionResult.Resolved>) -> Unit,
    onDismissMessage: () -> Unit,
    onConfirmRestore: () -> Unit = {},
    onCancelRestore: () -> Unit = {},
    modifier: Modifier = Modifier,
) {
    // Default sub-tab MUST be ACCESS_HISTORY per real-device feedback #11.
    // Sub-tabs are swipeable via HorizontalPager (compose foundation,
    // already a transitive dependency through material3); the tab row
    // and the pager share the pager state as the single source of truth.
    val tabs = RecordsTab.entries
    val pagerState = rememberPagerState(initialPage = uiState.defaultTab.index) { tabs.size }
    val selectedTab = tabs[pagerState.currentPage]
    val coroutineScope = rememberCoroutineScope()

    Surface(
        modifier = modifier.fillMaxSize(),
        color = MaterialTheme.colorScheme.background,
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding(),
        ) {
            PrimaryScrollableTabRow(
                selectedTabIndex = selectedTab.index,
                edgePadding = 8.dp,
            ) {
                tabs.forEach { tab ->
                    Tab(
                        selected = selectedTab == tab,
                        onClick = {
                            coroutineScope.launch { pagerState.animateScrollToPage(tab.index) }
                        },
                        text = { Text(tab.label) },
                    )
                }
            }

            uiState.message?.let { msg ->
                Card(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 8.dp),
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(12.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(msg, modifier = Modifier.weight(1f), style = MaterialTheme.typography.bodySmall)
                        TextButton(onClick = onDismissMessage) { Text("閉じる") }
                    }
                }
            }

            HorizontalPager(
                state = pagerState,
                modifier = Modifier.fillMaxSize(),
                beyondViewportPageCount = 1,
            ) { page ->
                when (tabs[page]) {
                    RecordsTab.ACCESS_HISTORY -> AccessHistorySection(
                        history = uiState.accessHistory,
                        badges = uiState.accessBadges,
                        onOpenOnMap = onOpenStationOnMap,
                        onDelete = onDeleteAccess,
                    )
                    RecordsTab.TRACK_LOGS -> TrackLogSection(
                        uiState = uiState,
                        onViewSession = onViewTrackSessionOnMap,
                        onDeleteSession = onDeleteTrackSession,
                        onDeleteAll = onDeleteTrackPoints,
                    )
                    RecordsTab.ACHIEVEMENT -> AchievementSection(uiState.summary, uiState.monthlySummary)
                    RecordsTab.SEARCH_AND_MANAGE -> SearchAndBackupSection(
                        uiState = uiState,
                        onSearchQueryChanged = onSearchQueryChanged,
                        onToggleManualAccess = onToggleManualAccess,
                        onToggleTarget = onToggleTarget,
                        onExportJson = onExportJsonClick,
                        onImportJson = onImportJsonClick,
                        onPickCsv = onPickCsvClick,
                        onRunDryRun = onRunCsvDryRun,
                        onCommitCsv = onCommitCsv,
                    )
                }
            }
        }
    }

    uiState.pendingRestoreMode?.let { mode ->
        AlertDialog(
            onDismissRequest = onCancelRestore,
            title = { Text(if (mode == BackupRestoreMode.OVERWRITE) "上書き復元の確認" else "マージ復元の確認") },
            text = {
                Text(
                    if (mode == BackupRestoreMode.OVERWRITE) {
                        "選択したファイルの内容で、現在のアクセス記録・指定駅・設定をすべて置き換えます。現在の記録は失われます。実行しますか？"
                    } else {
                        "選択したファイルのアクセス記録・指定駅を現在の記録へ統合し、設定を適用します。実行しますか？"
                    },
                )
            },
            confirmButton = {
                TextButton(onClick = onConfirmRestore, enabled = !uiState.isRestoring) {
                    Text(if (mode == BackupRestoreMode.OVERWRITE) "上書き復元する" else "マージ復元する")
                }
            },
            dismissButton = {
                TextButton(onClick = onCancelRestore) { Text("キャンセル") }
            },
        )
    }
}

@Composable
private fun AccessHistorySection(
    history: List<StationAccessEntity>,
    badges: Map<String, String>,
    onOpenOnMap: (String) -> Unit,
    onDelete: (String) -> Unit,
) {
    if (history.isEmpty()) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(24.dp),
            verticalArrangement = Arrangement.Center,
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Text("アクセス履歴はまだありません", style = MaterialTheme.typography.titleMedium)
            Text("測位を開始するか、「検索・管理」から手動記録できます。", style = MaterialTheme.typography.bodySmall)
        }
        return
    }
    val formatter = remember { SimpleDateFormat("yyyy/MM/dd HH:mm", Locale.JAPAN) }
    var pendingDelete by remember { mutableStateOf<StationAccessEntity?>(null) }
    pendingDelete?.let { item ->
        AlertDialog(
            onDismissRequest = { pendingDelete = null },
            title = { Text("アクセス記録の削除") },
            text = { Text("${item.stationNameSnapshot} のアクセス記録（${item.accessCount}回）を削除しますか？履歴は失われます。") },
            confirmButton = {
                TextButton(onClick = {
                    pendingDelete = null
                    onDelete(item.stationId)
                }) { Text("削除する") }
            },
            dismissButton = {
                TextButton(onClick = { pendingDelete = null }) { Text("キャンセル") }
            },
        )
    }
    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 16.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        item {
            Text(
                text = "赤新・黄新・今日新はmoyorieの記録に基づく推定です（ゲーム側の記録とは異なる場合があります）。",
                style = MaterialTheme.typography.bodySmall,
            )
        }
        items(history, key = { it.stationId }) { item ->
            val sourceLabel = when (AccessSource.fromCode(item.accessSource)) {
                AccessSource.AUTO -> "自動"
                AccessSource.MANUAL -> "手動"
                AccessSource.JSON_RESTORE -> "復元"
                AccessSource.CSV_IMPORT -> "CSV"
            }
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { onOpenOnMap(item.stationId) }
                    .padding(vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(item.stationNameSnapshot, style = MaterialTheme.typography.bodyLarge)
                        badges[item.stationId]?.let { badge ->
                            Badge { Text(badge, modifier = Modifier.padding(horizontal = 4.dp)) }
                        }
                        Badge { Text(sourceLabel, modifier = Modifier.padding(horizontal = 4.dp)) }
                    }
                    Text(item.lineNameSnapshot, style = MaterialTheme.typography.bodySmall)
                    Text(
                        text = if (item.lastAccessedAt > 0L) {
                            "${formatter.format(Date(item.lastAccessedAt))} ・ ${item.accessCount}回"
                        } else {
                            "日時不明 ・ ${item.accessCount}回"
                        },
                        style = MaterialTheme.typography.labelSmall,
                    )
                }
                TextButton(onClick = { pendingDelete = item }) {
                    Text("削除")
                }
            }
            HorizontalDivider()
        }
    }
}

@Composable
private fun TrackLogSection(
    uiState: RecordsUiState,
    onViewSession: (String?) -> Unit,
    onDeleteSession: (String) -> Unit,
    onDeleteAll: () -> Unit,
) {
    val formatter = remember { SimpleDateFormat("yyyy/MM/dd HH:mm", Locale.JAPAN) }
    var pendingDeleteSession by remember { mutableStateOf<TrackSessionSummary?>(null) }
    var showDeleteAllConfirm by remember { mutableStateOf(false) }
    pendingDeleteSession?.let { session ->
        AlertDialog(
            onDismissRequest = { pendingDeleteSession = null },
            title = { Text("移動セッションの削除") },
            text = { Text("この移動セッション（${session.pointCount}点）を削除しますか？元に戻せません。") },
            confirmButton = {
                TextButton(onClick = {
                    pendingDeleteSession = null
                    onDeleteSession(session.sessionId)
                }) { Text("削除する") }
            },
            dismissButton = {
                TextButton(onClick = { pendingDeleteSession = null }) { Text("キャンセル") }
            },
        )
    }
    if (showDeleteAllConfirm) {
        AlertDialog(
            onDismissRequest = { showDeleteAllConfirm = false },
            title = { Text("移動記録の一括削除") },
            text = { Text("保存されている移動記録 ${uiState.trackPointCount} 点をすべて削除しますか？元に戻せません。") },
            confirmButton = {
                TextButton(onClick = {
                    showDeleteAllConfirm = false
                    onDeleteAll()
                }) { Text("すべて削除する") }
            },
            dismissButton = {
                TextButton(onClick = { showDeleteAllConfirm = false }) { Text("キャンセル") }
            },
        )
    }
    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        item {
            Card(modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("移動記録（GPSログ）", style = MaterialTheme.typography.titleMedium)
                    Text("合計: ${uiState.trackPointCount} 点 / 推定 ${"%.2f".format(uiState.trackEstimatedBytes / 1024.0 / 1024.0)} MiB")
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(onClick = { onViewSession(null) }, enabled = uiState.trackPointCount >= 2) {
                            Text("全軌跡を表示")
                        }
                        OutlinedButton(onClick = { showDeleteAllConfirm = true }, enabled = uiState.trackPointCount > 0 && !uiState.isVacuumRunning) {
                            Text("一括削除")
                        }
                    }
                }
            }
        }
        if (uiState.trackSessions.isEmpty()) {
            item {
                Text("保存された移動セッションはありません。", style = MaterialTheme.typography.bodySmall)
            }
        } else {
            items(uiState.trackSessions, key = { it.sessionId }) { session ->
                Card(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { onViewSession(session.sessionId) },
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(12.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "${formatter.format(Date(session.startAtMs))} 〜 ${formatter.format(Date(session.endAtMs))}",
                                style = MaterialTheme.typography.bodyMedium,
                            )
                            Text(
                                text = "${session.pointCount} 点 ・ 約 ${"%.2f".format(session.estimatedDistanceMeters / 1_000.0)} km",
                                style = MaterialTheme.typography.bodySmall,
                            )
                        }
                        TextButton(onClick = { pendingDeleteSession = session }) { Text("削除") }
                    }
                }
            }
        }
    }

    if (uiState.isVacuumRunning) {
        AlertDialog(
            onDismissRequest = {},
            title = { Text("削除・最適化中") },
            text = {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    CircularProgressIndicator()
                    Text("移動記録を削除し、データベースを最適化しています...")
                }
            },
            confirmButton = {},
        )
    }
}

@Composable
private fun AchievementSection(summary: AchievementSummary, monthlySummary: MonthlyAccessSummary?) {
    var prefExpanded by rememberSaveable { mutableStateOf(true) }
    var lineExpanded by rememberSaveable { mutableStateOf(false) }

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        item {
            Card(modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("全国達成率", style = MaterialTheme.typography.titleMedium)
                    Text("${summary.nationalAccessed} / ${summary.nationalTotalActive} 駅（${"%.1f".format(summary.nationalRatio * 100)}%）")
                    LinearProgressIndicator(progress = { summary.nationalRatio }, modifier = Modifier.fillMaxWidth())
                    if (summary.archivedAccessedCount > 0 || summary.extraAccessedCount > 0) {
                        Text(
                            text = "別枠：削除済 ${summary.archivedAccessedCount} 件 / 拡張廃駅 ${summary.extraAccessedCount} 件",
                            style = MaterialTheme.typography.bodySmall,
                        )
                    }
                }
            }
        }
        monthlySummary?.let { monthly ->
            item {
                Card(modifier = Modifier.fillMaxWidth()) {
                    Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text("今月の新駅（${monthly.yearMonth}）", style = MaterialTheme.typography.titleMedium)
                        Text(
                            "今月の黄新 ${monthly.yellowNewCount} 駅／赤新 ${monthly.redNewCount} 駅" +
                                "／今月アクセス ${monthly.accessedThisMonthCount} 駅",
                        )
                        Text(
                            text = "moyorieの記録に基づく推定です。日時不明の記録は黄新・赤新に数えません。",
                            style = MaterialTheme.typography.bodySmall,
                        )
                    }
                }
            }
        }
        item {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { prefExpanded = !prefExpanded }
                    .padding(vertical = 4.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text("都道府県別（${summary.byPrefecture.size}）", style = MaterialTheme.typography.titleSmall)
                Text(if (prefExpanded) "▲" else "▼")
            }
        }
        if (prefExpanded) {
            items(summary.byPrefecture, key = { "pref_${it.key}" }) { bucket -> BucketRow(bucket) }
        }
        item {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { lineExpanded = !lineExpanded }
                    .padding(vertical = 4.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text("路線別（${summary.byLine.size}）", style = MaterialTheme.typography.titleSmall)
                Text(if (lineExpanded) "▲" else "▼")
            }
        }
        if (lineExpanded) {
            items(summary.byLine, key = { "line_${it.key}" }) { bucket -> BucketRow(bucket) }
        }
    }
}

@Composable
private fun BucketRow(bucket: AchievementBucket) {
    Column(modifier = Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(bucket.label, style = MaterialTheme.typography.bodyMedium)
            Text("${bucket.accessedCount} / ${bucket.totalActiveCount}", style = MaterialTheme.typography.bodySmall)
        }
        LinearProgressIndicator(progress = { bucket.ratio }, modifier = Modifier.fillMaxWidth())
    }
}

@Composable
private fun SearchAndBackupSection(
    uiState: RecordsUiState,
    onSearchQueryChanged: (String) -> Unit,
    onToggleManualAccess: (Station) -> Unit,
    onToggleTarget: (Station) -> Unit,
    onExportJson: () -> Unit,
    onImportJson: (BackupRestoreMode) -> Unit,
    onPickCsv: () -> Unit,
    onRunDryRun: (CsvColumnMapping) -> Unit,
    onCommitCsv: (List<CsvResolutionResult.Resolved>) -> Unit,
) {
    var nameCol by rememberSaveable { mutableStateOf("0") }
    var lineCol by rememberSaveable { mutableStateOf("1") }
    var tsCol by rememberSaveable { mutableStateOf("") }
    var countCol by rememberSaveable { mutableStateOf("") }
    var pendingAccessRemoval by remember { mutableStateOf<Station?>(null) }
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

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        item {
            var searchText by rememberSaveable { mutableStateOf(uiState.searchQuery) }
            OutlinedTextField(
                value = searchText,
                onValueChange = { value ->
                    searchText = value
                    onSearchQueryChanged(value)
                },
                modifier = Modifier.fillMaxWidth(),
                label = { Text("駅名・かな・正式路線名で検索") },
                singleLine = true,
            )
        }
        items(uiState.searchResults, key = { it.station.stationId }) { res ->
            val st = res.station
            val accessed = st.stationId in uiState.accessedStationIds
            val targeted = st.stationId in uiState.targetStationIds
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = if (st.isEkimemoActive) st.name else "${st.name}（拡張廃駅）",
                        style = MaterialTheme.typography.bodyMedium,
                    )
                    Text(st.primaryLineName, style = MaterialTheme.typography.bodySmall)
                }
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    OutlinedButton(onClick = {
                        if (accessed) pendingAccessRemoval = st else onToggleManualAccess(st)
                    }) {
                        Text(if (accessed) "済" else "記録")
                    }
                    OutlinedButton(onClick = { onToggleTarget(st) }) {
                        Text(if (targeted) "指定中" else "指定")
                    }
                }
            }
            HorizontalDivider()
        }
        item {
            Card(modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("一括JSONバックアップ", style = MaterialTheme.typography.titleMedium)
                    Text("アクセス記録・指定駅・設定を保存します（移動記録と画面位置は対象外）。", style = MaterialTheme.typography.bodySmall)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(onClick = onExportJson) { Text("出力") }
                        OutlinedButton(onClick = { onImportJson(BackupRestoreMode.MERGE) }, enabled = !uiState.isRestoring) { Text("マージ復元") }
                        OutlinedButton(onClick = { onImportJson(BackupRestoreMode.OVERWRITE) }, enabled = !uiState.isRestoring) { Text("上書き復元") }
                    }
                }
            }
        }
        item {
            Card(modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("汎用CSVインポート（UTF-8 / Shift_JIS 自動判別）", style = MaterialTheme.typography.titleMedium)
                    Button(onClick = onPickCsv, enabled = !uiState.isCsvBusy) {
                        Text(if (uiState.isCsvBusy) "処理中..." else "CSVファイルを選択")
                    }

                    uiState.csvPreview?.let { preview ->
                        Text("判定文字コード: ${preview.charsetName}", style = MaterialTheme.typography.labelMedium)
                        preview.rows.forEachIndexed { idx, row ->
                            Text("[$idx] ${row.joinToString(" | ")}", style = MaterialTheme.typography.bodySmall)
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            OutlinedTextField(value = nameCol, onValueChange = { nameCol = it }, label = { Text("駅名列") }, modifier = Modifier.weight(1f))
                            OutlinedTextField(value = lineCol, onValueChange = { lineCol = it }, label = { Text("路線列") }, modifier = Modifier.weight(1f))
                            OutlinedTextField(value = tsCol, onValueChange = { tsCol = it }, label = { Text("日時列") }, modifier = Modifier.weight(1f))
                            OutlinedTextField(value = countCol, onValueChange = { countCol = it }, label = { Text("回数列") }, modifier = Modifier.weight(1f))
                        }
                        Button(
                            enabled = !uiState.isCsvBusy,
                            onClick = {
                                onRunDryRun(
                                    CsvColumnMapping(
                                        stationNameCol = nameCol.toIntOrNull(),
                                        lineNameCol = lineCol.toIntOrNull(),
                                        accessedAtCol = tsCol.toIntOrNull(),
                                        accessCountCol = countCol.toIntOrNull(),
                                    ),
                                )
                            },
                        ) { Text("取り込み確認") }
                    }

                    uiState.csvPlan?.let { plan ->
                        Text("解決済: ${plan.resolved.size} / 要確認: ${plan.needsReview.size} / 未解決: ${plan.unresolved.size}")
                        val unknownDateCount = plan.resolved.count { it.accessedAtMs <= 0L }
                        if (unknownDateCount > 0) {
                            Text(
                                "うち日時不明 $unknownDateCount 件は、アクセス済み（日時不明）として取り込みます。",
                                style = MaterialTheme.typography.bodySmall,
                            )
                        }
                        plan.needsReview.take(10).forEach { nr ->
                            Text("要確認 [${nr.rowIndex}]: ${nr.rawRow.joinToString(",")} → 候補 ${nr.candidates.joinToString("/") { it.name }}", style = MaterialTheme.typography.bodySmall)
                        }
                        Button(onClick = { onCommitCsv(emptyList()) }, enabled = plan.resolved.isNotEmpty() && !uiState.isCsvBusy) {
                            Text("解決済 ${plan.resolved.size} 件を保存")
                        }
                    }
                }
            }
        }
    }
}

@Preview(showBackground = true)
@Composable
private fun RecordsScreenPreview() {
    MaterialTheme {
        RecordsScreen(
            uiState = RecordsUiState(
                accessHistory = listOf(
                    StationAccessEntity("1", 1000L, 1_798_500_000_000L, 2, 0, "函館", "JR函館本線", 41.77, 140.72, 1_798_500_000_000L),
                ),
            ),
            onOpenStationOnMap = {}, onDeleteAccess = {}, onSearchQueryChanged = {},
            onToggleManualAccess = {}, onToggleTarget = {}, onViewTrackSessionOnMap = {},
            onDeleteTrackSession = {}, onDeleteTrackPoints = {}, onExportJsonClick = {},
            onImportJsonClick = {}, onPickCsvClick = {}, onRunCsvDryRun = {}, onCommitCsv = {},
            onDismissMessage = {},
        )
    }
}
