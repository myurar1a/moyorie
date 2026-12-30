package io.github.myurar1a.moyorie

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.adaptive.currentWindowAdaptiveInfo
import androidx.compose.material3.adaptive.navigationsuite.NavigationSuiteScaffold
import androidx.compose.material3.adaptive.navigationsuite.NavigationSuiteScaffoldDefaults
import androidx.compose.material3.adaptive.navigationsuite.NavigationSuiteType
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
import androidx.compose.ui.res.painterResource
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
import io.github.myurar1a.moyorie.feature.home.FullscreenState
import io.github.myurar1a.moyorie.feature.home.HomeScreen
import io.github.myurar1a.moyorie.feature.home.HomeViewModel
import io.github.myurar1a.moyorie.feature.records.RecordsScreen
import io.github.myurar1a.moyorie.feature.records.RecordsViewModel
import io.github.myurar1a.moyorie.feature.settings.SettingsScreen
import io.github.myurar1a.moyorie.feature.settings.SettingsViewModel
import io.github.myurar1a.moyorie.feature.tracking.AppDisplayStateHolder
import io.github.myurar1a.moyorie.feature.tracking.StartTrigger
import io.github.myurar1a.moyorie.feature.tracking.TrackingForegroundService
import io.github.myurar1a.moyorie.feature.tracking.TrackingStateHolder
import io.github.myurar1a.moyorie.feature.tracking.TrackingTtsController
import io.github.myurar1a.moyorie.feature.tracking.VibrationController
import java.io.ByteArrayOutputStream
import java.io.InputStream
import javax.inject.Inject
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private enum class TopTab(val route: String, val label: String, val iconRes: Int) {
    HOME("home", "探索", R.drawable.ic_tab_explore),
    RECORDS("records", "記録", R.drawable.ic_tab_records),
    SETTINGS("settings", "設定", R.drawable.ic_tab_settings),
}

@AndroidEntryPoint
class MainActivity : ComponentActivity() {

    @Inject
    lateinit var trackingStateHolder: TrackingStateHolder

    @Inject
    lateinit var trackingTtsController: TrackingTtsController

    @Inject
    lateinit var appDisplayStateHolder: AppDisplayStateHolder

    @Inject
    lateinit var vibrationController: VibrationController

    /** Multi-window (split / freeform / bubble) state, fed to the fullscreen state machine. */
    private var inMultiWindowMode by mutableStateOf(false)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        inMultiWindowMode = isInMultiWindowMode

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
                // Keep status/navigation bar icons readable against the map
                // in both app themes (no platform ActionBar anymore).
                val transparent = android.graphics.Color.TRANSPARENT
                enableEdgeToEdge(
                    statusBarStyle = if (isDark) {
                        SystemBarStyle.dark(transparent)
                    } else {
                        SystemBarStyle.light(transparent, transparent)
                    },
                    navigationBarStyle = if (isDark) {
                        SystemBarStyle.dark(transparent)
                    } else {
                        SystemBarStyle.light(transparent, transparent)
                    },
                )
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

            // Explore fullscreen state machine (design §4.4). Manual and
            // auto-suppressed survive rotation; nothing is persisted, so a
            // cold start always begins non-fullscreen (unless multi-window
            // auto entry applies).
            var fullscreenManual by rememberSaveable { mutableStateOf(false) }
            var fullscreenAutoSuppressed by rememberSaveable { mutableStateOf(false) }
            val fullscreenState = FullscreenState(
                manual = fullscreenManual,
                autoSuppressed = fullscreenAutoSuppressed,
                inMultiWindow = inMultiWindowMode,
                autoSetting = settingsState.settings.fullscreenAutoInMultiWindow,
            )
            fun applyFullscreenState(next: FullscreenState) {
                fullscreenManual = next.manual
                fullscreenAutoSuppressed = next.autoSuppressed
            }
            // Multi-window transitions reset the auto-suppression.
            LaunchedEffect(inMultiWindowMode) {
                applyFullscreenState(fullscreenState.onMultiWindowChanged(inMultiWindowMode))
            }
            LaunchedEffect(settingsState.settings.fullscreenAutoInMultiWindow) {
                applyFullscreenState(
                    fullscreenState.onAutoSettingChanged(
                        settingsState.settings.fullscreenAutoInMultiWindow,
                    ),
                )
            }

            // One-shot my-location permission flow: grant -> run the request.
            var pendingOneShot by rememberSaveable { mutableStateOf(false) }
            val oneShotPermLauncher = rememberLauncherForActivityResult(
                contract = ActivityResultContracts.RequestMultiplePermissions(),
            ) { result ->
                if (pendingOneShot && result[Manifest.permission.ACCESS_FINE_LOCATION] == true) {
                    homeVm.onMyLocationClicked()
                }
                pendingOneShot = false
            }

            MoyorieTheme(darkTheme = isDark) {
                val navController = rememberNavController()
                val navBackStack by navController.currentBackStackEntryAsState()
                val currentRoute = navBackStack?.destination?.route
                val isExploreFullscreen = fullscreenState.effective &&
                    currentRoute == TopTab.HOME.route
                // Banner suppression: foreground + (fullscreen or explore
                // tab). Records/settings keep showing the banner. Writing
                // both fields atomically also dismisses a banner that is
                // already visible when suppression turns on.
                LaunchedEffect(isExploreFullscreen, currentRoute) {
                    appDisplayStateHolder.update(
                        isFullscreen = isExploreFullscreen,
                        isExploreTabVisible = currentRoute == TopTab.HOME.route,
                    )
                }
                BackHandler(enabled = isExploreFullscreen) {
                    applyFullscreenState(fullscreenState.exitRequested())
                }
                fun navigateToTab(tab: TopTab) {
                    navController.navigate(tab.route) {
                        popUpTo(navController.graph.findStartDestination().id) {
                            saveState = true
                        }
                        launchSingleTop = true
                        restoreState = true
                    }
                    if (tab == TopTab.RECORDS) recordsVm.reloadAll()
                    if (tab == TopTab.SETTINGS) settingsVm.refreshSystemState()
                }

                NavigationSuiteScaffold(
                    layoutType = if (isExploreFullscreen) {
                        NavigationSuiteType.None
                    } else {
                        NavigationSuiteScaffoldDefaults.calculateFromAdaptiveInfo(
                            currentWindowAdaptiveInfo(),
                        )
                    },
                    navigationSuiteItems = {
                        TopTab.entries.forEach { tab ->
                            item(
                                selected = currentRoute == tab.route,
                                onClick = {
                                    // Leaving explore clears manual fullscreen.
                                    applyFullscreenState(fullscreenState.onLeaveExploreTab())
                                    navigateToTab(tab)
                                },
                                icon = {
                                    Icon(
                                        painter = painterResource(tab.iconRes),
                                        contentDescription = tab.label,
                                    )
                                },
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
                                onMyLocationClicked = {
                                    val fineGranted = ContextCompat.checkSelfPermission(
                                        this@MainActivity,
                                        Manifest.permission.ACCESS_FINE_LOCATION,
                                    ) == PackageManager.PERMISSION_GRANTED
                                    if (fineGranted) {
                                        homeVm.onMyLocationClicked()
                                    } else {
                                        pendingOneShot = true
                                        oneShotPermLauncher.launch(
                                            arrayOf(
                                                Manifest.permission.ACCESS_FINE_LOCATION,
                                                Manifest.permission.ACCESS_COARSE_LOCATION,
                                            ),
                                        )
                                    }
                                },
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
                                isFullscreen = isExploreFullscreen,
                                isManualFullscreen = fullscreenState.manual &&
                                    currentRoute == TopTab.HOME.route,
                                isAutoOnlyFullscreen = fullscreenState.isAutoOnly &&
                                    currentRoute == TopTab.HOME.route,
                                inMultiWindow = inMultiWindowMode,
                                onEnterFullscreen = {
                                    applyFullscreenState(fullscreenState.enterManual())
                                },
                                onExitFullscreen = {
                                    applyFullscreenState(fullscreenState.exitRequested())
                                },
                                onNavigateTab = { route ->
                                    // Menu navigation exits fullscreen first
                                    // (suppressing multi-window auto re-entry).
                                    applyFullscreenState(fullscreenState.exitRequested())
                                    TopTab.entries.firstOrNull { it.route == route }
                                        ?.let { navigateToTab(it) }
                                },
                                onZoomBy = homeVm::zoomBy,
                                onBearingChanged = homeVm::onBearingChanged,
                                onSetPinColorMode = homeVm::setStationPinColorMode,
                                onSetPinAttrOutlineEnabled = homeVm::setStationPinAttrAccessOutlineEnabled,
                                onSetAccessedFillEnabled = homeVm::setVoronoiAccessedFillEnabled,
                                onSetAccessedFillColor = homeVm::setVoronoiAccessedFillColor,
                                onSetZoomButtonsVisible = homeVm::setZoomButtonsVisible,
                                onDismissOneShot = homeVm::dismissOneShot,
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
                                onTestVibration = { pattern, count -> vibrationController.playTest(pattern, count) },
                                onRefetchStationDataForAttr = settingsVm::forceRebuildStationDb,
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

    override fun onMultiWindowModeChanged(isInMultiWindowMode: Boolean) {
        super.onMultiWindowModeChanged(isInMultiWindowMode)
        inMultiWindowMode = isInMultiWindowMode
    }

    override fun onStart() {
        super.onStart()
        appDisplayStateHolder.setAppInForeground(true)
    }

    override fun onStop() {
        appDisplayStateHolder.setAppInForeground(false)
        super.onStop()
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
