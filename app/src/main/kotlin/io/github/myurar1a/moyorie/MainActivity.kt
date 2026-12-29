package io.github.myurar1a.moyorie

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.adaptive.navigationsuite.NavigationSuiteScaffold
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.ContextCompat
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import dagger.hilt.android.AndroidEntryPoint
import io.github.myurar1a.moyorie.core.database.backup.BackupRestoreMode
import io.github.myurar1a.moyorie.core.database.backup.MoyorieBackupV1
import io.github.myurar1a.moyorie.core.model.ThemeMode
import io.github.myurar1a.moyorie.core.model.TrackingState
import io.github.myurar1a.moyorie.feature.home.HomeScreen
import io.github.myurar1a.moyorie.feature.home.HomeViewModel
import io.github.myurar1a.moyorie.feature.records.RecordsScreen
import io.github.myurar1a.moyorie.feature.records.RecordsViewModel
import io.github.myurar1a.moyorie.feature.settings.SettingsScreen
import io.github.myurar1a.moyorie.feature.settings.SettingsViewModel
import io.github.myurar1a.moyorie.feature.tracking.StartTrigger
import io.github.myurar1a.moyorie.feature.tracking.TrackingForegroundService
import io.github.myurar1a.moyorie.feature.tracking.TrackingStateHolder
import io.github.myurar1a.moyorie.feature.tracking.TrackingTtsController
import java.io.ByteArrayOutputStream
import java.io.InputStream
import javax.inject.Inject
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private enum class TopTab(val route: String, val label: String, val symbol: String) {
    HOME("home", "探索", "◎"),
    RECORDS("records", "記録", "≡"),
    SETTINGS("settings", "設定", "⚙"),
}

@AndroidEntryPoint
class MainActivity : ComponentActivity() {

    @Inject
    lateinit var trackingStateHolder: TrackingStateHolder

    @Inject
    lateinit var trackingTtsController: TrackingTtsController

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()

        setContent {
            val homeVm: HomeViewModel = hiltViewModel()
            val recordsVm: RecordsViewModel = hiltViewModel()
            val settingsVm: SettingsViewModel = hiltViewModel()

            val homeState by homeVm.uiState.collectAsStateWithLifecycle()
            val recordsState by recordsVm.uiState.collectAsStateWithLifecycle()
            val settingsState by settingsVm.uiState.collectAsStateWithLifecycle()

            val systemDark = isSystemInDarkTheme()
            val isDark = when (settingsState.settings.themeMode) {
                ThemeMode.SYSTEM -> systemDark
                ThemeMode.LIGHT -> false
                ThemeMode.DARK -> true
            }

            LaunchedEffect(isDark) {
                homeVm.setDarkTheme(isDark)
            }

            var showOnboarding by rememberSaveable { mutableStateOf(!OnboardingPrefs.isCompleted(this@MainActivity)) }
            // Saved across rotation/process recreation while the file picker
            // is open; losing this silently turned an overwrite restore
            // into a merge restore. The export payload itself lives in
            // RecordsViewModel (too large for saved-instance state).
            var pendingRestoreModeName by rememberSaveable { mutableStateOf(BackupRestoreMode.MERGE.name) }
            val pendingRestoreMode = BackupRestoreMode.entries.firstOrNull { it.name == pendingRestoreModeName }
                ?: BackupRestoreMode.MERGE
            val ioScope = rememberCoroutineScope()

            val startPermLauncher = rememberLauncherForActivityResult(
                contract = ActivityResultContracts.RequestMultiplePermissions(),
            ) { result ->
                if (result[Manifest.permission.ACCESS_FINE_LOCATION] == true) {
                    TrackingForegroundService.startForegroundSafely(this@MainActivity, StartTrigger.USER_ACTIVITY)
                }
            }

            // All file I/O runs off the main thread with a size cap; the
            // picker callbacks themselves only dispatch.
            val exportLauncher = rememberLauncherForActivityResult(
                contract = ActivityResultContracts.CreateDocument("application/json"),
            ) { uri ->
                val payload = recordsVm.consumePendingExportJson()
                if (uri == null || payload == null) return@rememberLauncherForActivityResult
                ioScope.launch {
                    val result = runCatching {
                        withContext(Dispatchers.IO) {
                            val out = contentResolver.openOutputStream(uri)
                                ?: error("出力先を開けませんでした")
                            out.use { it.write(payload.toByteArray(Charsets.UTF_8)) }
                        }
                    }
                    result.onSuccess { recordsVm.onExportWritten() }
                        .onFailure { recordsVm.showMessage("バックアップの出力に失敗しました: ${it.message}") }
                }
            }

            val importJsonLauncher = rememberLauncherForActivityResult(
                contract = ActivityResultContracts.OpenDocument(),
            ) { uri ->
                if (uri == null) return@rememberLauncherForActivityResult
                val mode = pendingRestoreMode
                ioScope.launch {
                    val result = runCatching {
                        withContext(Dispatchers.IO) {
                            val input = contentResolver.openInputStream(uri)
                                ?: error("ファイルを開けませんでした")
                            input.use { it.readBytesLimited(MAX_IMPORT_BYTES).toString(Charsets.UTF_8) }
                        }
                    }
                    result.onSuccess { raw ->
                        if (raw.isBlank()) {
                            recordsVm.showMessage("バックアップファイルが空です")
                        } else {
                            // Staged for explicit confirmation in Records.
                            recordsVm.stageRestoreBackupJson(raw, mode)
                        }
                    }.onFailure { recordsVm.showMessage("バックアップの読み込みに失敗しました: ${it.message}") }
                }
            }

            val importCsvLauncher = rememberLauncherForActivityResult(
                contract = ActivityResultContracts.OpenDocument(),
            ) { uri ->
                if (uri == null) return@rememberLauncherForActivityResult
                ioScope.launch {
                    val result = runCatching {
                        withContext(Dispatchers.IO) {
                            val input = contentResolver.openInputStream(uri)
                                ?: error("ファイルを開けませんでした")
                            input.use { it.readBytesLimited(MAX_IMPORT_BYTES) }
                        }
                    }
                    result.onSuccess { bytes -> recordsVm.loadCsvBytes(bytes) }
                        .onFailure { recordsVm.showMessage("CSVの読み込みに失敗しました: ${it.message}") }
                }
            }

            MoyorieTheme(darkTheme = isDark) {
                val navController = rememberNavController()
                val navBackStack by navController.currentBackStackEntryAsState()
                val currentRoute = navBackStack?.destination?.route

                NavigationSuiteScaffold(
                    navigationSuiteItems = {
                        TopTab.entries.forEach { tab ->
                            item(
                                selected = currentRoute == tab.route,
                                onClick = {
                                    navController.navigate(tab.route) {
                                        popUpTo(navController.graph.findStartDestination().id) {
                                            saveState = true
                                        }
                                        launchSingleTop = true
                                        restoreState = true
                                    }
                                    if (tab == TopTab.RECORDS) recordsVm.reloadAll()
                                    if (tab == TopTab.SETTINGS) settingsVm.refreshSystemState()
                                },
                                icon = { Text(tab.symbol) },
                                label = { Text(tab.label) },
                            )
                        }
                    },
                ) {
                    NavHost(
                        navController = navController,
                        startDestination = TopTab.HOME.route,
                        modifier = Modifier.fillMaxSize(),
                        enterTransition = { EnterTransition.None },
                        exitTransition = { ExitTransition.None },
                        popEnterTransition = { EnterTransition.None },
                        popExitTransition = { ExitTransition.None },
                    ) {
                        composable(TopTab.HOME.route) {
                            val renderer = homeVm.resolveActiveRenderer(settingsState.settings.mapEngine)
                            HomeScreen(
                                uiState = homeState,
                                renderer = renderer,
                                onStart = {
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
                                        startPermLauncher.launch(
                                            arrayOf(
                                                Manifest.permission.ACCESS_FINE_LOCATION,
                                                Manifest.permission.ACCESS_COARSE_LOCATION,
                                                Manifest.permission.POST_NOTIFICATIONS,
                                            ),
                                        )
                                    }
                                },
                                onPause = {
                                    if (trackingStateHolder.snapshot.value.trackingState == TrackingState.Running) startService(
                                        TrackingForegroundService.createActionIntent(
                                            this@MainActivity,
                                            TrackingForegroundService.ACTION_PAUSE,
                                        ),
                                    )
                                },
                                onResume = {
                                    if (trackingStateHolder.snapshot.value.trackingState == TrackingState.Paused) startService(
                                        TrackingForegroundService.createActionIntent(
                                            this@MainActivity,
                                            TrackingForegroundService.ACTION_RESUME,
                                        ),
                                    )
                                },
                                onStop = {
                                    if (trackingStateHolder.snapshot.value.trackingState != TrackingState.Stopped) startService(
                                        TrackingForegroundService.createActionIntent(
                                            this@MainActivity,
                                            TrackingForegroundService.ACTION_STOP,
                                        ),
                                    )
                                },
                                onToggleLines = homeVm::toggleLayerLines,
                                onToggleVoronoi = homeVm::toggleLayerVoronoi,
                                onToggleDistanceCircles = homeVm::toggleLayerDistanceCircles,
                                onSetMapEngine = homeVm::setMapEngine,
                                onToggleShowArchived = homeVm::toggleShowArchived,
                                onToggleShowExtraClosed = homeVm::toggleShowExtraClosed,
                                onMyLocationClicked = homeVm::onMyLocationClicked,
                                onResetNorth = homeVm::resetBearingNorth,
                                onClearTrack = homeVm::clearTrackOverlay,
                                onCameraMoved = homeVm::onCameraMoved,
                                onUserCameraGesture = homeVm::onUserCameraGesture,
                                onClusterTapped = homeVm::onClusterTapped,
                                onStyleLoadFailed = homeVm::onStyleLoadFailed,
                                onRetryMapStyle = homeVm::retryMapStyle,
                                onDismissError = homeVm::dismissError,
                                onDismissStyleError = homeVm::dismissStyleError,
                                onSelectStation = homeVm::selectStation,
                                onClearSelection = homeVm::clearStationSelection,
                                onToggleManualAccess = homeVm::toggleManualAccess,
                                onToggleTarget = homeVm::toggleTargetStation,
                                onSearchQueryChanged = homeVm::updateSearchQuery,
                            )
                        }

                        composable(TopTab.RECORDS.route) {
                            RecordsScreen(
                                uiState = recordsState,
                                onOpenStationOnMap = { stationId ->
                                    homeVm.selectStationById(stationId)
                                    navController.navigate(TopTab.HOME.route) {
                                        popUpTo(navController.graph.findStartDestination().id) {
                                            saveState = true
                                        }
                                        launchSingleTop = true
                                        restoreState = true
                                    }
                                },
                                onDeleteAccess = recordsVm::deleteAccess,
                                onSearchQueryChanged = recordsVm::updateSearchQuery,
                                onToggleManualAccess = recordsVm::toggleManualAccess,
                                onToggleTarget = recordsVm::toggleTargetStation,
                                onViewTrackSessionOnMap = { sessionId ->
                                    recordsVm.loadTrackPointsForSession(sessionId) { pts ->
                                        homeVm.showTrackPointsOnMap(pts)
                                        navController.navigate(TopTab.HOME.route) {
                                            popUpTo(navController.graph.findStartDestination().id) {
                                                saveState = true
                                            }
                                            launchSingleTop = true
                                            restoreState = true
                                        }
                                    }
                                },
                                onDeleteTrackSession = recordsVm::deleteTrackSession,
                                onDeleteTrackPoints = recordsVm::deleteAllTrackPoints,
                                onExportJsonClick = {
                                    recordsVm.exportBackupJson {
                                        exportLauncher.launch(MoyorieBackupV1.FILE_NAME)
                                    }
                                },
                                onImportJsonClick = { mode ->
                                    pendingRestoreModeName = mode.name
                                    importJsonLauncher.launch(arrayOf("application/json", "*/*"))
                                },
                                onPickCsvClick = {
                                    importCsvLauncher.launch(arrayOf("text/csv", "text/comma-separated-values", "*/*"))
                                },
                                onRunCsvDryRun = recordsVm::runCsvDryRun,
                                onCommitCsv = recordsVm::commitCsvPlan,
                                onDismissMessage = recordsVm::clearMessage,
                                onConfirmRestore = recordsVm::confirmStagedRestore,
                                onCancelRestore = recordsVm::cancelStagedRestore,
                            )
                        }

                        composable(TopTab.SETTINGS.route) {
                            SettingsScreen(
                                uiState = settingsState,
                                onUpdateSettings = settingsVm::updateSettings,
                                onUpdateStationDb = settingsVm::checkAndUpdateStationDb,
                                onOpenOverlaySettings = {
                                    runCatching {
                                        startActivity(
                                            Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION).apply {
                                                data = Uri.parse("package:$packageName")
                                            },
                                        )
                                    }
                                },
                                onOpenUsageAccessSettings = {
                                    runCatching { startActivity(Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS)) }
                                },
                                onTestTtsSpeak = {
                                    if (trackingStateHolder.snapshot.value.trackingState == TrackingState.Stopped) {
                                        // Speak directly: a TTS test must not
                                        // start location tracking as a side
                                        // effect. While tracking, route via
                                        // the service so the boot audio
                                        // restriction is honored.
                                        trackingTtsController.speak(
                                            "moyorie の音声テストです。",
                                            settingsState.settings.ttsSpeechRate,
                                        )
                                    } else {
                                        startService(
                                            Intent(this@MainActivity, TrackingForegroundService::class.java).apply {
                                                action = TrackingForegroundService.ACTION_SPEAK_TEST
                                            },
                                        )
                                    }
                                },
                                onReopenOnboarding = { showOnboarding = true },
                                onDismissDbMessage = settingsVm::clearDbMessage,
                                onDismissSettingsMessage = settingsVm::clearSettingsMessage,
                            )
                        }
                    }
                }

                if (showOnboarding) {
                    OnboardingDialog(
                        onFinished = {
                            OnboardingPrefs.markCompleted(this@MainActivity)
                            showOnboarding = false
                            settingsVm.refreshSystemState()
                        },
                    )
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
private fun MoyorieTheme(
    darkTheme: Boolean,
    content: @Composable () -> Unit,
) {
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

/** Upper bound for picked backup/CSV files, to avoid OOM on a huge file. */
private const val MAX_IMPORT_BYTES = 64L * 1024 * 1024

private fun InputStream.readBytesLimited(maxBytes: Long): ByteArray {
    val out = ByteArrayOutputStream()
    val buffer = ByteArray(64 * 1024)
    var total = 0L
    while (true) {
        val read = read(buffer)
        if (read < 0) break
        total += read
        require(total <= maxBytes) { "ファイルが大きすぎます（上限 ${maxBytes / 1024 / 1024} MB）" }
        out.write(buffer, 0, read)
    }
    return out.toByteArray()
}
