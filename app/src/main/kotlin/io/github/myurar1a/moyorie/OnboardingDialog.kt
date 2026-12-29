package io.github.myurar1a.moyorie

import android.Manifest
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.PowerManager
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner

/**
 * 4-step progressive onboarding per docs/04 §4:
 * 1. Location (while in use) + Notifications
 * 2. Always Allow location (Quick Settings Tile explanation)
 * 3. Battery optimization (Doze) exclusion guidance
 * 4. Overlay permission (optional, skippable)
 */
@Composable
fun OnboardingDialog(
    onFinished: () -> Unit,
) {
    val context = LocalContext.current
    var step by rememberSaveable { mutableIntStateOf(0) }

    val step1Launcher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestMultiplePermissions(),
    ) { step = 1 }

    val step2Launcher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission(),
    ) { step = 2 }

    // Re-check on every resume: returning from the battery/overlay settings
    // screens must refresh the status text (remember(step) alone kept the
    // stale pre-settings value).
    var resumeTick by remember { mutableIntStateOf(0) }
    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) resumeTick++
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }
    val isIgnoringDoze = remember(step, resumeTick) {
        val pm = ContextCompat.getSystemService(context, PowerManager::class.java)
        pm?.isIgnoringBatteryOptimizations(context.packageName) == true
    }

    AlertDialog(
        onDismissRequest = onFinished,
        title = { Text("初回セットアップ（${step + 1} / 4）") },
        text = {
            Column(modifier = Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                when (step) {
                    0 -> {
                        Text("① 位置情報（使用中）と通知", style = MaterialTheme.typography.titleSmall)
                        Text("最寄り駅の判定と通知表示のために、位置情報と通知の許可が必要です。")
                        Button(onClick = {
                            step1Launcher.launch(
                                arrayOf(
                                    Manifest.permission.ACCESS_FINE_LOCATION,
                                    Manifest.permission.ACCESS_COARSE_LOCATION,
                                    Manifest.permission.POST_NOTIFICATIONS,
                                ),
                            )
                        }) { Text("権限を許可する") }
                    }
                    1 -> {
                        Text("② 位置情報「常に許可」", style = MaterialTheme.typography.titleSmall)
                        Text("クイック設定タイルから画面を閉じずに測位を開始するには「常に許可」が必要です（アプリからの手動開始のみならスキップ可）。")
                        Button(onClick = {
                            step2Launcher.launch(Manifest.permission.ACCESS_BACKGROUND_LOCATION)
                        }) { Text("設定ダイアログを開く") }
                    }
                    2 -> {
                        Text("③ バッテリー最適化の除外（Doze対策）", style = MaterialTheme.typography.titleSmall)
                        Text(
                            if (isIgnoringDoze) {
                                "すでに最適化対象外に設定されています。"
                            } else {
                                "バックグラウンド測位がOSに停止されないよう、バッテリー最適化から除外することを推奨します。"
                            },
                        )
                        if (!isIgnoringDoze) {
                            OutlinedButton(onClick = {
                                runCatching {
                                    context.startActivity(
                                        Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS),
                                    )
                                }
                            }) { Text("バッテリー設定を開く") }
                        }
                    }
                    else -> {
                        Text("④ オーバーレイ表示（任意）", style = MaterialTheme.typography.titleSmall)
                        Text("他のアプリ上に最寄り駅バナーやミニHUDを重ね表示する場合に許可してください。未許可でも通常の通知・測位は動作します（バナーのみ使用不可）。")
                        OutlinedButton(onClick = {
                            runCatching {
                                context.startActivity(
                                    Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION).apply {
                                        data = Uri.parse("package:${context.packageName}")
                                    },
                                )
                            }
                        }) { Text("オーバーレイ設定を開く") }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = {
                if (step < 3) step++ else onFinished()
            }) {
                Text(if (step < 3) "次へ" else "完了")
            }
        },
        dismissButton = {
            TextButton(onClick = onFinished) { Text("スキップ") }
        },
    )
}

object OnboardingPrefs {
    private const val PREF_NAME = "moyorie_device_ui"
    private const val KEY_DONE = "onboarding_done"

    fun isCompleted(context: Context): Boolean =
        context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE).getBoolean(KEY_DONE, false)

    fun markCompleted(context: Context) {
        context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE).edit().putBoolean(KEY_DONE, true).apply()
    }
}
