package io.github.myurar1a.moyorie

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import android.view.WindowManager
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
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.background
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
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
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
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
import io.github.myurar1a.moyorie.feature.home.FullscreenEnvironment
import io.github.myurar1a.moyorie.feature.home.FullscreenState
import io.github.myurar1a.moyorie.feature.home.HomeScreen
import io.github.myurar1a.moyorie.feature.home.TopBarAppearanceLogic
import io.github.myurar1a.moyorie.feature.home.HomeViewModel
import io.github.myurar1a.moyorie.feature.records.RecordsScreen
import io.github.myurar1a.moyorie.feature.records.RecordsViewModel
import io.github.myurar1a.moyorie.feature.settings.SettingsScreen
import io.github.myurar1a.moyorie.feature.settings.SettingsViewModel
import io.github.myurar1a.moyorie.feature.tracking.AppDisplayStateHolder
import io.github.myurar1a.moyorie.feature.tracking.StartTrigger
import io.github.myurar1a.moyorie.feature.tracking.TrackingForegroundService
import io.github.myurar1a.moyorie.feature.tracking.TrackingStateHolder
import io.github.myurar1a.moyorie.feature.tracking.TrackingNotifications
import io.github.myurar1a.moyorie.feature.tracking.TrackingTtsController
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

            // Keep-screen-on (UX round 4): only while Running and the
            // setting is ON, on every tab; pause/stop clears the flag.
            val keepScreenOn = settingsState.settings.keepScreenOnWhileTracking &&
                homeState.tracking.trackingState == TrackingState.Running
            LaunchedEffect(keepScreenOn) {
                if (keepScreenOn) {
                    window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                } else {
                    window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                }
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
            // Previous environment values, kept across recompositions and
            // recreation. Rebuilding FullscreenState with the *current*
            // environment and then feeding that same value to
            // onMultiWindowChanged() is a no-op, so autoSuppressed never
            // reset and re-entering a split did not auto-enter fullscreen
            // again. Reconciling against the previous environment fixes
            // that: any change resets the suppression synchronously.
            var prevInMultiWindow by rememberSaveable { mutableStateOf<Boolean?>(null) }
            var prevAutoSetting by rememberSaveable { mutableStateOf<Boolean?>(null) }
            val currentEnv = FullscreenEnvironment(
                inMultiWindow = inMultiWindowMode,
                autoSetting = settingsState.settings.fullscreenAutoInMultiWindow,
            )
            val previousEnv = if (prevInMultiWindow != null && prevAutoSetting != null) {
                FullscreenEnvironment(prevInMultiWindow!!, prevAutoSetting!!)
            } else {
                null
            }
            val fullscreenState = FullscreenState(
                manual = fullscreenManual,
                autoSuppressed = fullscreenAutoSuppressed,
            ).reconciled(previousEnv, currentEnv)
            fun applyFullscreenState(next: FullscreenState) {
                fullscreenManual = next.manual
                fullscreenAutoSuppressed = next.autoSuppressed
            }
            // Persist the reconciled suppression and remember the
            // environment for the next change.
            LaunchedEffect(currentEnv) {
                if (previousEnv != null && previousEnv != currentEnv) {
                    fullscreenAutoSuppressed = false
                }
                prevInMultiWindow = currentEnv.inMultiWindow
                prevAutoSetting = currentEnv.autoSetting
            }
            // Station-search sheet request for the explore tab (fullscreen
            // menu on the records/settings tabs navigates there and opens it).
            var searchSheetRequestNonce by rememberSaveable { mutableStateOf(0) }
            var showFullscreenMenu by rememberSaveable { mutableStateOf(false) }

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
                // Fullscreen continues across tab switches (UX round 3):
                // the navigation suite stays hidden on every tab and the
                // records/settings tabs get the thin bar + overlay menu.
                val isFullscreen = fullscreenState.effective
                val isExploreFullscreen = isFullscreen &&
                    currentRoute == TopTab.HOME.route
                // Banner suppression: foreground + (fullscreen on any tab
                // or explore tab). Writing both fields atomically also
                // dismisses a banner that is already visible when
                // suppression turns on. The holder's policy already
                // suppresses for fullscreen regardless of tab; the UI
                // side just has to report the effective state truthfully.
                LaunchedEffect(isFullscreen, currentRoute) {
                    appDisplayStateHolder.update(
                        isFullscreen = isFullscreen,
                        isExploreTabVisible = currentRoute == TopTab.HOME.route,
                    )
                }
                // Back priority: sheet/dialog (handlers inside the tabs,
                // composed later) > settings detail > fullscreen exit >
                // tab history (default NavHost back).
                BackHandler(enabled = isFullscreen && !showFullscreenMenu) {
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

                Column(modifier = Modifier.fillMaxSize()) {
                  Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
                  Column(modifier = Modifier.fillMaxSize()) {
                    if (isFullscreen && currentRoute != TopTab.HOME.route) {
                        FullscreenThinBar(
                            nearestLabel = homeState.tracking.nearestStation?.let { nearest ->
                                "${nearest.station.name} / " +
                                    TrackingNotifications.formatDistance(
                                        nearest.displayDistanceMeters,
                                    ) + " ・ ${nearest.station.primaryLineName}"
                            } ?: when (homeState.tracking.trackingState) {
                                TrackingState.Stopped -> "停止中"
                                TrackingState.Paused -> "一時停止中"
                                TrackingState.Running -> "測位中 ・ 最寄り駅を探索中"
                            },
                            onOpenMenu = { showFullscreenMenu = true },
                            settings = settingsState.settings,
                        )
                    }
                    NavHost(
                        navController = navController,
                        startDestination = TopTab.HOME.route,
                        modifier = Modifier.weight(1f),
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
                                    // Fullscreen continues on the other tab.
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
                                onRecordManualAccess = homeVm::recordManualAccess,
                                onSetVoronoiShowGameSpec = homeVm::setVoronoiShowGameSpec,
                                onSetVoronoiShowRealDistance = homeVm::setVoronoiShowRealDistance,
                                onSetVoronoiGameColor = homeVm::setVoronoiGameColor,
                                onSetVoronoiRealColor = homeVm::setVoronoiRealColor,
                                searchSheetRequestNonce = searchSheetRequestNonce,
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
                                onRefetchStationDataForAttr = settingsVm::forceRebuildStationDb,
                                onReopenOnboarding = { showOnboarding = true },
                                onDismissDbMessage = settingsVm::clearDbMessage,
                                onDismissSettingsMessage = settingsVm::clearSettingsMessage,
                            )
                        }
                    }
                  }
                  }
                  if (!isFullscreen) {
                    // Self-implemented low navigation bar (UX round 4):
                    // configurable height (default 48dp, labels off by
                    // default), one step (8dp) lower in multi-window.
                    val navHeightDp = (settingsState.settings.navigationBarHeightDp
                        .coerceIn(36, 80) - if (inMultiWindowMode) 8 else 0)
                        .coerceAtLeast(36)
                    Surface(
                        color = MaterialTheme.colorScheme.surface,
                        tonalElevation = 2.dp,
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .navigationBarsPadding()
                                .height(navHeightDp.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            TopTab.entries.forEach { tab ->
                                val selected = currentRoute == tab.route
                                Column(
                                    modifier = Modifier
                                        .weight(1f)
                                        .fillMaxSize()
                                        .clickable { navigateToTab(tab) }
                                        .padding(vertical = 2.dp),
                                    horizontalAlignment = Alignment.CenterHorizontally,
                                    verticalArrangement = Arrangement.Center,
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .clip(RoundedCornerShape(50))
                                            .background(
                                                if (selected) {
                                                    MaterialTheme.colorScheme.secondaryContainer
                                                } else {
                                                    androidx.compose.ui.graphics.Color.Transparent
                                                },
                                            )
                                            .padding(horizontal = 16.dp, vertical = 2.dp),
                                        contentAlignment = Alignment.Center,
                                    ) {
                                        Icon(
                                            painter = painterResource(tab.iconRes),
                                            contentDescription = tab.label,
                                            tint = if (selected) {
                                                MaterialTheme.colorScheme.onSecondaryContainer
                                            } else {
                                                MaterialTheme.colorScheme.onSurfaceVariant
                                            },
                                        )
                                    }
                                    if (settingsState.settings.navigationBarShowLabels) {
                                        Text(
                                            tab.label,
                                            style = MaterialTheme.typography.labelSmall,
                                            color = if (selected) {
                                                MaterialTheme.colorScheme.onSurface
                                            } else {
                                                MaterialTheme.colorScheme.onSurfaceVariant
                                            },
                                        )
                                    }
                                }
                            }
                        }
                    }
                  }
                }

                if (showFullscreenMenu && isFullscreen) {
                    FullscreenMenuSheet(
                        onDismiss = { showFullscreenMenu = false },
                        onNavigateTab = { tab ->
                            showFullscreenMenu = false
                            navigateToTab(tab)
                        },
                        onOpenSearch = {
                            showFullscreenMenu = false
                            navigateToTab(TopTab.HOME)
                            searchSheetRequestNonce++
                        },
                        onExitFullscreen = {
                            showFullscreenMenu = false
                            applyFullscreenState(fullscreenState.exitRequested())
                        },
                    )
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

/**
 * Thin nearest-station bar shown on the records/settings tabs while
 * fullscreen continues there, with the overlay menu button. The
 * explore tab has its own bar inside HomeScreen.
 */
@Composable
private fun FullscreenThinBar(
    nearestLabel: String,
    onOpenMenu: () -> Unit,
    settings: io.github.myurar1a.moyorie.core.model.AppSettings =
        io.github.myurar1a.moyorie.core.model.AppSettings(),
) {
    // Same top-bar appearance set as the explore bars (UX round 4);
    // menu button at top-start like everywhere else.
    val appearance = TopBarAppearanceLogic.resolve(
        settings = settings,
        themeBackground = MaterialTheme.colorScheme.surface,
        themeContent = MaterialTheme.colorScheme.onSurface,
    )
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .statusBarsPadding()
            .padding(horizontal = 12.dp, vertical = 8.dp),
        shape = RoundedCornerShape(12.dp),
        color = appearance.background,
        contentColor = appearance.content,
        tonalElevation = 4.dp,
        shadowElevation = 4.dp,
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(42.dp)
                .padding(horizontal = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconButton(
                onClick = onOpenMenu,
                modifier = Modifier
                    .size(36.dp)
                    .background(
                        appearance.content.copy(alpha = appearance.iconScrimAlpha),
                        CircleShape,
                    ),
            ) {
                Icon(
                    painter = painterResource(R.drawable.ic_app_menu),
                    contentDescription = "メニュー",
                    modifier = Modifier.size(22.dp),
                )
            }
            Text(
                text = nearestLabel,
                style = MaterialTheme.typography.titleSmall,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f).padding(start = 6.dp),
            )
        }
    }
}

private data class FullscreenMenuTile(
    val iconRes: Int,
    val label: String,
    val onClick: () -> Unit,
)

/**
 * Fullscreen overlay menu (icon + label tile grid) for the
 * records/settings tabs. There is no bottom exit button on these tabs,
 * so the exit tile is promoted to the top. Station search navigates to
 * the explore tab and opens its search sheet; fullscreen continues.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun FullscreenMenuSheet(
    onDismiss: () -> Unit,
    onNavigateTab: (TopTab) -> Unit,
    onOpenSearch: () -> Unit,
    onExitFullscreen: () -> Unit,
) {
    // Back closes the sheet before the fullscreen-exit handler runs.
    BackHandler(enabled = true) { onDismiss() }
    // Tiles only, no title, thin custom handle, fixed 3-column grid
    // (UX round 4; same shape as the explore menu).
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        dragHandle = {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = 6.dp),
                contentAlignment = Alignment.Center,
            ) {
                Box(
                    modifier = Modifier
                        .width(28.dp)
                        .height(3.dp)
                        .clip(CircleShape)
                        .background(MaterialTheme.colorScheme.outlineVariant),
                )
            }
        },
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            val tiles = listOf(
                FullscreenMenuTile(R.drawable.ic_tab_explore, "探索") {
                    onNavigateTab(TopTab.HOME)
                },
                FullscreenMenuTile(R.drawable.ic_tab_records, "記録") {
                    onNavigateTab(TopTab.RECORDS)
                },
                FullscreenMenuTile(R.drawable.ic_tab_settings, "設定") {
                    onNavigateTab(TopTab.SETTINGS)
                },
                FullscreenMenuTile(R.drawable.ic_app_search, "駅検索", onOpenSearch),
                FullscreenMenuTile(
                    R.drawable.ic_app_fullscreen_exit,
                    "フルスクリーン解除",
                    onExitFullscreen,
                ),
            )
            tiles.chunked(3).forEach { rowTiles ->
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    rowTiles.forEach { tile ->
                        Surface(
                            shape = RoundedCornerShape(16.dp),
                            color = MaterialTheme.colorScheme.surfaceVariant,
                            modifier = Modifier
                                .weight(1f)
                                .clickable(onClick = tile.onClick)
                                .semantics { role = Role.Button },
                        ) {
                            Column(
                                modifier = Modifier.padding(vertical = 14.dp, horizontal = 4.dp),
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                Icon(
                                    painter = painterResource(tile.iconRes),
                                    contentDescription = null,
                                    modifier = Modifier.size(28.dp),
                                )
                                Text(
                                    tile.label,
                                    style = MaterialTheme.typography.labelLarge,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                    }
                    repeat(3 - rowTiles.size) { Box(modifier = Modifier.weight(1f)) }
                }
            }
            Box(modifier = Modifier.height(16.dp))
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
