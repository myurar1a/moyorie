package io.github.myurar1a.moyorie.feature.records

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.PrimaryTabRow
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import io.github.myurar1a.moyorie.core.database.backup.BackupRestoreMode
import io.github.myurar1a.moyorie.core.database.backup.CsvColumnMapping
import io.github.myurar1a.moyorie.core.database.backup.CsvResolutionResult
import io.github.myurar1a.moyorie.core.model.Station

@Composable
fun RecordsScreen(
    uiState: RecordsUiState,
    onSearchQueryChanged: (String) -> Unit,
    onToggleManualAccess: (Station) -> Unit,
    onToggleTarget: (Station) -> Unit,
    onViewTrackOnMap: () -> Unit,
    onDeleteTrackPoints: () -> Unit,
    onExportJsonClick: () -> Unit,
    onImportJsonClick: (BackupRestoreMode) -> Unit,
    onPickCsvClick: () -> Unit,
    onRunCsvDryRun: (CsvColumnMapping) -> Unit,
    onCommitCsv: (List<CsvResolutionResult.Resolved>) -> Unit,
    onDismissMessage: () -> Unit,
    modifier: Modifier = Modifier,
) {
    var selectedSection by remember { mutableIntStateOf(0) }
    val sections = listOf("達成率", "検索・記録", "移動ログ", "移行")

    Column(modifier = modifier.fillMaxSize()) {
        PrimaryTabRow(selectedTabIndex = selectedSection) {
            sections.forEachIndexed { idx, title ->
                Tab(
                    selected = selectedSection == idx,
                    onClick = { selectedSection = idx },
                    text = { Text(title) },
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

        when (selectedSection) {
            0 -> AchievementSection(uiState.summary)
            1 -> SearchSection(uiState, onSearchQueryChanged, onToggleManualAccess, onToggleTarget)
            2 -> TrackLogSection(uiState, onViewTrackOnMap, onDeleteTrackPoints)
            3 -> BackupCsvSection(uiState, onExportJsonClick, onImportJsonClick, onPickCsvClick, onRunCsvDryRun, onCommitCsv)
        }
    }
}

@Composable
private fun AchievementSection(summary: AchievementSummary) {
    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        item {
            Card(modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("全国達成率（駅メモ収録駅のみ分母）", style = MaterialTheme.typography.titleMedium)
                    Text("${summary.nationalAccessed} / ${summary.nationalTotalActive} 駅 (${"%.1f".format(summary.nationalRatio * 100)}%)")
                    LinearProgressIndicator(progress = { summary.nationalRatio }, modifier = Modifier.fillMaxWidth())
                    if (summary.archivedAccessedCount > 0 || summary.extraAccessedCount > 0) {
                        Text(
                            text = "別枠：削除済み過去アクセス ${summary.archivedAccessedCount} 件 / 拡張廃駅 ${summary.extraAccessedCount} 件",
                            style = MaterialTheme.typography.bodySmall,
                        )
                    }
                }
            }
        }
        item { Text("都道府県別", style = MaterialTheme.typography.titleSmall) }
        items(summary.byPrefecture, key = { "pref_${it.key}" }) { bucket ->
            BucketRow(bucket)
        }
        item { Text("路線別", style = MaterialTheme.typography.titleSmall) }
        items(summary.byLine.take(100), key = { "line_${it.key}" }) { bucket ->
            BucketRow(bucket)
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
private fun SearchSection(
    uiState: RecordsUiState,
    onQueryChanged: (String) -> Unit,
    onToggleAccess: (Station) -> Unit,
    onToggleTarget: (Station) -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        OutlinedTextField(
            value = uiState.searchQuery,
            onValueChange = onQueryChanged,
            modifier = Modifier.fillMaxWidth(),
            label = { Text("駅名・かな・正式路線名で検索") },
            singleLine = true,
        )
        LazyColumn(verticalArrangement = Arrangement.spacedBy(6.dp)) {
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
                        OutlinedButton(onClick = { onToggleAccess(st) }) {
                            Text(if (accessed) "済" else "記録")
                        }
                        OutlinedButton(onClick = { onToggleTarget(st) }) {
                            Text(if (targeted) "指定中" else "指定")
                        }
                    }
                }
                HorizontalDivider()
            }
        }
    }
}

@Composable
private fun TrackLogSection(
    uiState: RecordsUiState,
    onViewOnMap: () -> Unit,
    onDeleteAll: () -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Card(modifier = Modifier.fillMaxWidth()) {
            Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("移動記録（track_points）", style = MaterialTheme.typography.titleMedium)
                Text("件数: ${uiState.trackPointCount} 件")
                Text("推定使用量: ${"%.2f".format(uiState.trackEstimatedBytes / 1024.0 / 1024.0)} MiB")
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(onClick = onViewOnMap, enabled = uiState.trackPointCount >= 2) {
                Text("地図で軌跡を表示")
            }
            OutlinedButton(onClick = onDeleteAll, enabled = uiState.trackPointCount > 0 && !uiState.isVacuumRunning) {
                Text("すべて削除")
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
                    Text("移動記録を削除し VACUUM を実行しています...")
                }
            },
            confirmButton = {},
        )
    }
}

@Composable
private fun BackupCsvSection(
    uiState: RecordsUiState,
    onExportJson: () -> Unit,
    onImportJson: (BackupRestoreMode) -> Unit,
    onPickCsv: () -> Unit,
    onRunDryRun: (CsvColumnMapping) -> Unit,
    onCommitCsv: (List<CsvResolutionResult.Resolved>) -> Unit,
) {
    var nameCol by remember { mutableStateOf("0") }
    var lineCol by remember { mutableStateOf("1") }
    var tsCol by remember { mutableStateOf("") }
    var countCol by remember { mutableStateOf("") }

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item {
            Card(modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("一括JSONバックアップ（moyorie_backup_v1.json）", style = MaterialTheme.typography.titleMedium)
                    Text("移動記録および端末ローカルUI状態は対象外です。", style = MaterialTheme.typography.bodySmall)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(onClick = onExportJson) { Text("出力") }
                        OutlinedButton(onClick = { onImportJson(BackupRestoreMode.MERGE) }) { Text("マージ復元") }
                        OutlinedButton(onClick = { onImportJson(BackupRestoreMode.OVERWRITE) }) { Text("上書き復元") }
                    }
                }
            }
        }
        item {
            Card(modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("汎用CSVインポート（UTF-8 / CP932 自動判別）", style = MaterialTheme.typography.titleMedium)
                    Button(onClick = onPickCsv) { Text("CSVファイルを選択") }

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
                        ) { Text("ドライラン検証") }
                    }

                    uiState.csvPlan?.let { plan ->
                        Text("解決済: ${plan.resolved.size} / 要確認: ${plan.needsReview.size} / 未解決: ${plan.unresolved.size}")
                        plan.needsReview.take(10).forEach { nr ->
                            Text("要確認 [${nr.rowIndex}]: ${nr.rawRow.joinToString(",")} -> 候補 ${nr.candidates.joinToString("/") { it.name }}", style = MaterialTheme.typography.bodySmall)
                        }
                        Button(onClick = { onCommitCsv(emptyList()) }, enabled = plan.resolved.isNotEmpty()) {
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
                summary = AchievementSummary(
                    nationalAccessed = 1234,
                    nationalTotalActive = 9372,
                    archivedAccessedCount = 2,
                    extraAccessedCount = 0,
                    byPrefecture = listOf(AchievementBucket("13", "東京都", 210, 650)),
                    byLine = listOf(AchievementBucket("1", "JR山手線", 25, 30)),
                ),
            ),
            onSearchQueryChanged = {},
            onToggleManualAccess = {},
            onToggleTarget = {},
            onViewTrackOnMap = {},
            onDeleteTrackPoints = {},
            onExportJsonClick = {},
            onImportJsonClick = {},
            onPickCsvClick = {},
            onRunCsvDryRun = {},
            onCommitCsv = {},
            onDismissMessage = {},
        )
    }
}
