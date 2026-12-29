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
import javax.inject.Inject

private enum class TopTab(val route: String, val label: String, val symbol: String) {
    HOME("home", "探索", "◎"),
    RECORDS("records", "記録", "≡"),
    SETTINGS("settings", "設定", "⚙"),
}

@AndroidEntryPoint
class MainActivity : ComponentActivity() {

    @Inject
    lateinit var trackingStateHolder: TrackingStateHolder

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

            var showOnboarding by remember { mutableStateOf(!OnboardingPrefs.isCompleted(this@MainActivity)) }
            var pendingExportJson by remember { mutableStateOf<String?>(null) }
            var pendingRestoreMode by remember { mutableStateOf(BackupRestoreMode.MERGE) }

            val startPermLauncher = rememberLauncherForActivityResult(
                contract = ActivityResultContracts.RequestMultiplePermissions(),
            ) { result ->
                if (result[Manifest.permission.ACCESS_FINE_LOCATION] == true) {
                    TrackingForegroundService.startForegroundSafely(this@MainActivity, StartTrigger.USER_ACTIVITY)
                }
            }

            val exportLauncher = rememberLauncherForActivityResult(
                contract = ActivityResultContracts.CreateDocument("application/json"),
            ) { uri ->
                val payload = pendingExportJson ?: return@rememberLauncherForActivityResult
                if (uri != null) {
                    contentResolver.openOutputStream(uri)?.use { out ->
                        out.write(payload.toByteArray(Charsets.UTF_8))
                    }
                }
                pendingExportJson = null
            }

            val importJsonLauncher = rememberLauncherForActivityResult(
                contract = ActivityResultContracts.OpenDocument(),
            ) { uri ->
                if (uri != null) {
                    val raw = contentResolver.openInputStream(uri)?.use { it.readBytes().toString(Charsets.UTF_8) }
                    if (!raw.isNullOrBlank()) {
                        recordsVm.restoreBackupJson(raw, pendingRestoreMode)
                    }
                }
            }

            val importCsvLauncher = rememberLauncherForActivityResult(
                contract = ActivityResultContracts.OpenDocument(),
            ) { uri ->
                if (uri != null) {
                    val bytes = contentResolver.openInputStream(uri)?.use { it.readBytes() }
                    if (bytes != null) recordsVm.loadCsvBytes(bytes)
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
                                    startService(
                                        TrackingForegroundService.createActionIntent(
                                            this@MainActivity,
                                            TrackingForegroundService.ACTION_PAUSE,
                                        ),
                                    )
                                },
                                onResume = {
                                    startService(
                                        TrackingForegroundService.createActionIntent(
                                            this@MainActivity,
                                            TrackingForegroundService.ACTION_RESUME,
                                        ),
                                    )
                                },
                                onStop = {
                                    startService(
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
                                onClusterTapped = homeVm::onClusterTapped,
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
                                    recordsVm.exportBackupJson { raw ->
                                        pendingExportJson = raw
                                        exportLauncher.launch(MoyorieBackupV1.FILE_NAME)
                                    }
                                },
                                onImportJsonClick = { mode ->
                                    pendingRestoreMode = mode
                                    importJsonLauncher.launch(arrayOf("application/json", "*/*"))
                                },
                                onPickCsvClick = {
                                    importCsvLauncher.launch(arrayOf("text/csv", "text/comma-separated-values", "*/*"))
                                },
                                onRunCsvDryRun = recordsVm::runCsvDryRun,
                                onCommitCsv = recordsVm::commitCsvPlan,
                                onDismissMessage = recordsVm::clearMessage,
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
                                        TrackingForegroundService.startForegroundSafely(
                                            this@MainActivity,
                                            StartTrigger.USER_ACTIVITY,
                                        )
                                    }
                                    startService(
                                        Intent(this@MainActivity, TrackingForegroundService::class.java).apply {
                                            action = TrackingForegroundService.ACTION_SPEAK_TEST
                                        },
                                    )
                                },
                                onReopenOnboarding = { showOnboarding = true },
                                onDismissDbMessage = settingsVm::clearDbMessage,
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
