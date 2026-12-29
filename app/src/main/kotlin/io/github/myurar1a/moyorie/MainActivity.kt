package io.github.myurar1a.moyorie

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dagger.hilt.android.AndroidEntryPoint
import io.github.myurar1a.moyorie.core.database.preferences.AppSettingsDataStore
import io.github.myurar1a.moyorie.core.location.LocationSource
import io.github.myurar1a.moyorie.core.map.MapRenderer
import io.github.myurar1a.moyorie.core.model.AppSettings
import io.github.myurar1a.moyorie.core.model.TrackingState
import io.github.myurar1a.moyorie.core.privilege.PrivilegeExecutor
import io.github.myurar1a.moyorie.core.updater.AppUpdater
import io.github.myurar1a.moyorie.feature.tracking.StartTrigger
import io.github.myurar1a.moyorie.feature.tracking.TrackingForegroundService
import io.github.myurar1a.moyorie.feature.tracking.TrackingNotifications
import io.github.myurar1a.moyorie.feature.tracking.TrackingStateHolder
import kotlinx.coroutines.launch
import javax.inject.Inject

/**
 * Temporary Phase 3 verification shell exposing Start/Pause/Resume/Stop, nearest-station readout,
 * and TTS toggle + test utterance trigger inside the running location-only FGS.
 * Production 3-tab UI will be built in Phase 4.
 */
@AndroidEntryPoint
class MainActivity : ComponentActivity() {

    @Inject lateinit var locationSource: LocationSource
    @Inject lateinit var mapRenderers: Set<@JvmSuppressWildcards MapRenderer>
    @Inject lateinit var privilegeExecutor: PrivilegeExecutor
    @Inject lateinit var appUpdater: AppUpdater
    @Inject lateinit var trackingStateHolder: TrackingStateHolder
    @Inject lateinit var appSettingsDataStore: AppSettingsDataStore

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        val engines = mapRenderers.map { it.engine.name }.sorted().joinToString(", ")

        setContent {
            val snapshot by trackingStateHolder.snapshot.collectAsStateWithLifecycle()
            val settings by appSettingsDataStore.settings.collectAsStateWithLifecycle(initialValue = AppSettings())
            val scope = rememberCoroutineScope()

            val permissionLauncher = rememberLauncherForActivityResult(
                contract = ActivityResultContracts.RequestMultiplePermissions(),
            ) { result ->
                if (result[Manifest.permission.ACCESS_FINE_LOCATION] == true) {
                    TrackingForegroundService.startForegroundSafely(this, StartTrigger.USER_ACTIVITY)
                }
            }

            MoyorieTheme {
                Scaffold(modifier = Modifier.fillMaxSize()) { innerPadding ->
                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(innerPadding)
                            .verticalScroll(rememberScrollState())
                            .padding(20.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Text(
                            text = "モヨリー (Phase 3 測位・TTS 検証UI)",
                            style = MaterialTheme.typography.headlineSmall,
                        )
                        Text(
                            text = "appId: ${BuildConfig.APPLICATION_ID} / loc: ${locationSource.id} / maps: $engines",
                            style = MaterialTheme.typography.bodySmall,
                        )
                        Text(
                            text = "privilege: ${privilegeExecutor.backendName} / updater: ${appUpdater.channelName}",
                            style = MaterialTheme.typography.bodySmall,
                        )

                        Card(modifier = Modifier.fillMaxWidth()) {
                            Column(
                                modifier = Modifier.padding(16.dp),
                                verticalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                Text(
                                    text = "状態: ${snapshot.trackingState} (音声制限: ${snapshot.isAudioHardeningRestricted})",
                                    style = MaterialTheme.typography.titleMedium,
                                )
                                val nearest = snapshot.nearestStation
                                Text(
                                    text = if (nearest != null) {
                                        "最寄り駅: ${nearest.station.name}（${nearest.station.primaryLineName}） / ${TrackingNotifications.formatDistance(nearest.distanceMeters)}"
                                    } else {
                                        "最寄り駅: 未取得"
                                    },
                                )
                                snapshot.lastFix?.let { fix ->
                                    Text(
                                        text = "座標: ${"%.5f".format(fix.lat)}, ${"%.5f".format(fix.lng)} (精度 ${"%.1f".format(fix.accuracyMeters)}m)",
                                        style = MaterialTheme.typography.bodySmall,
                                    )
                                }
                                snapshot.lastTtsSpoken?.let { spoken ->
                                    Text(text = "最終発話: $spoken", style = MaterialTheme.typography.bodySmall)
                                }
                                snapshot.lastError?.let { err ->
                                    Text(
                                        text = "エラー: $err",
                                        color = MaterialTheme.colorScheme.error,
                                        style = MaterialTheme.typography.bodySmall,
                                    )
                                }
                            }
                        }

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Button(
                                modifier = Modifier.weight(1f),
                                enabled = snapshot.trackingState == TrackingState.Stopped,
                                onClick = {
                                    val fineGranted = ContextCompat.checkSelfPermission(
                                        this@MainActivity,
                                        Manifest.permission.ACCESS_FINE_LOCATION,
                                    ) == PackageManager.PERMISSION_GRANTED
                                    if (fineGranted) {
                                        TrackingForegroundService.startForegroundSafely(
                                            this@MainActivity,
                                            StartTrigger.USER_ACTIVITY,
                                        )
                                    } else {
                                        permissionLauncher.launch(
                                            arrayOf(
                                                Manifest.permission.ACCESS_FINE_LOCATION,
                                                Manifest.permission.ACCESS_COARSE_LOCATION,
                                                Manifest.permission.POST_NOTIFICATIONS,
                                            ),
                                        )
                                    }
                                },
                            ) {
                                Text("開始")
                            }
                            OutlinedButton(
                                modifier = Modifier.weight(1f),
                                enabled = snapshot.trackingState == TrackingState.Running,
                                onClick = {
                                    startService(
                                        TrackingForegroundService.createActionIntent(
                                            this@MainActivity,
                                            TrackingForegroundService.ACTION_PAUSE,
                                        ),
                                    )
                                },
                            ) {
                                Text("一時停止")
                            }
                        }

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Button(
                                modifier = Modifier.weight(1f),
                                enabled = snapshot.trackingState == TrackingState.Paused,
                                onClick = {
                                    startService(
                                        TrackingForegroundService.createActionIntent(
                                            this@MainActivity,
                                            TrackingForegroundService.ACTION_RESUME,
                                        ),
                                    )
                                },
                            ) {
                                Text("再開")
                            }
                            OutlinedButton(
                                modifier = Modifier.weight(1f),
                                enabled = snapshot.trackingState != TrackingState.Stopped,
                                onClick = {
                                    startService(
                                        TrackingForegroundService.createActionIntent(
                                            this@MainActivity,
                                            TrackingForegroundService.ACTION_STOP,
                                        ),
                                    )
                                },
                            ) {
                                Text("終了")
                            }
                        }

                        Card(modifier = Modifier.fillMaxWidth()) {
                            Column(
                                modifier = Modifier.padding(16.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                ) {
                                    Text("TTS 読み上げ ON/OFF")
                                    Switch(
                                        checked = settings.ttsEnabled,
                                        onCheckedChange = { enabled ->
                                            scope.launch {
                                                appSettingsDataStore.update { it.copy(ttsEnabled = enabled) }
                                            }
                                        },
                                    )
                                }
                                Button(
                                    modifier = Modifier.fillMaxWidth(),
                                    enabled = snapshot.trackingState != TrackingState.Stopped,
                                    onClick = {
                                        startService(
                                            Intent(this@MainActivity, TrackingForegroundService::class.java).apply {
                                                action = TrackingForegroundService.ACTION_SPEAK_TEST
                                            },
                                        )
                                    },
                                ) {
                                    Text("FGS内 TTS テスト発話（location単独検証）")
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        if (trackingStateHolder.snapshot.value.trackingState != TrackingState.Stopped) {
            runCatching {
                startService(
                    TrackingForegroundService.createActionIntent(
                        this,
                        TrackingForegroundService.ACTION_REFRESH_FOREGROUND_CAPABILITY,
                    ),
                )
            }
        }
    }
}

@Composable
private fun MoyorieTheme(content: @Composable () -> Unit) {
    val darkTheme = isSystemInDarkTheme()
    val context = LocalContext.current
    val colorScheme = if (darkTheme) {
        dynamicDarkColorScheme(context)
    } else {
        dynamicLightColorScheme(context)
    }
    MaterialTheme(
        colorScheme = colorScheme,
        content = content,
    )
}
