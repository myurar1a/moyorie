package io.github.myurar1a.moyorie.feature.tracking

import android.app.ForegroundServiceStartNotAllowedException
import android.app.Service
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ServiceInfo
import android.content.res.Configuration
import android.os.IBinder
import android.service.quicksettings.TileService
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import dagger.hilt.android.AndroidEntryPoint
import io.github.myurar1a.moyorie.core.database.preferences.AppSettingsDataStore
import io.github.myurar1a.moyorie.core.database.user.StationAccessEntity
import io.github.myurar1a.moyorie.core.database.user.TargetStationEntity
import io.github.myurar1a.moyorie.core.database.user.TrackLogMaintenanceManager
import io.github.myurar1a.moyorie.core.database.user.TrackPointEntity
import io.github.myurar1a.moyorie.core.database.user.UserDao
import io.github.myurar1a.moyorie.core.engine.DistanceCalculators
import io.github.myurar1a.moyorie.core.engine.NearbyQueryConfig
import io.github.myurar1a.moyorie.core.engine.NearbyStationResolver
import io.github.myurar1a.moyorie.core.location.LocationFix
import io.github.myurar1a.moyorie.core.location.LocationSource
import io.github.myurar1a.moyorie.core.location.LocationStreamConfig
import io.github.myurar1a.moyorie.core.model.AccessFacts
import io.github.myurar1a.moyorie.core.model.AccessSource
import io.github.myurar1a.moyorie.core.model.AppSettings
import io.github.myurar1a.moyorie.core.model.NearbyLimitType
import io.github.myurar1a.moyorie.core.model.NearbyStation
import io.github.myurar1a.moyorie.core.model.NewStationClassifier
import io.github.myurar1a.moyorie.core.model.NewStationEvent
import io.github.myurar1a.moyorie.core.model.NewStationState
import io.github.myurar1a.moyorie.core.model.ReNotifyMode
import io.github.myurar1a.moyorie.core.model.TrackingState
import io.github.myurar1a.moyorie.feature.tracking.overlay.OverlayController
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import javax.inject.Inject
import kotlin.random.Random

/**
 * Single Source of Truth Foreground Service managing location tracking, nearest-station detection,
 * auto-fill recording, track logging, target-station hysteresis alerts, notifications, and TTS.
 *
 * Manifest declares `foregroundServiceType="location"` ONLY per docs/03 §2 primary strategy.
 * [StartTrigger] and [isAudioHardeningRestricted] are pre-wired so switching to
 * `location|mediaPlayback` dynamic gating later requires minimal diff if OEM tests demand it.
 *
 * Lifecycle invariants (see [decideTrackingCommand] / [TrackingSessionGate]):
 * - Only ACTION_START from Stopped creates a session. Pause/resume/stop/refresh/
 *   speak-test delivered to a stopped service stop the instance instead of
 *   leaving a non-foreground ghost.
 * - `START_NOT_STICKY`: no session state is persisted, so a sticky restart
 *   could not restore Paused / boot audio restriction and must not silently
 *   resume tracking as a fresh user start.
 * - Every transition advances the session generation; in-flight fix work can
 *   only commit notification/banner/TTS/snapshot side effects for the current
 *   generation.
 * - A failed or silently-completing location stream is surfaced via
 *   `lastError` + the ongoing notification and re-subscribed with bounded
 *   backoff while Running, instead of leaving a zombie "Running" state.
 */
@AndroidEntryPoint
class TrackingForegroundService : Service() {

    @Inject lateinit var locationSource: LocationSource
    @Inject lateinit var appSettingsDataStore: AppSettingsDataStore
    @Inject lateinit var userDao: UserDao
    @Inject lateinit var trackLogMaintenanceManager: TrackLogMaintenanceManager
    @Inject lateinit var stationCatalogProvider: StationCatalogProvider
    @Inject lateinit var trackingStateHolder: TrackingStateHolder
    @Inject lateinit var foregroundAppMonitor: ForegroundAppMonitor
    @Inject lateinit var ttsController: TrackingTtsController
    @Inject lateinit var overlayController: OverlayController
    @Inject lateinit var vibrationController: VibrationController

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val sessionGate = TrackingSessionGate()

    /** Serializes prune/VACUUM across fix, pause, and stop paths. */
    private val maintenanceMutex = Mutex()

    /** True while the stop-path prune/VACUUM is still running. */
    @Volatile private var stopMaintenanceInFlight: Boolean = false
    private var locationStreamJob: Job? = null
    private var screenReceiverRegistered = false

    private val cooldownTracker = StationNotificationCooldownTracker()
    private val trackLogFilter = TrackLogFilter()

    /** Per-stay dedupe for 赤新/黄新/今日新 detection vibration. */
    private val newStationDetectionTracker = NewStationDetectionTracker()

    /** Latest classification of the nearest station (ongoing badge). */
    @Volatile private var lastNearestNewStationState: NewStationState? = null

    /**
     * Single pending re-notify timer (see [ReNotifyPolicy]). Guarded by
     * [reNotifyLock]; lock ordering is session-gate lock -> [reNotifyLock]
     * (arming happens inside the generation-gated fix commit), and no path
     * takes them in the reverse order.
     */
    private data class PendingReNotify(
        val armId: Long,
        val stationId: String,
        val generation: Long,
        val stationSinceMs: Long,
        val delaySeconds: Int,
        val fireAtMs: Long,
        /** Timer kept running through a pause (remaining time preserved). */
        val survivedPause: Boolean = false,
    )

    private val reNotifyLock = Any()
    private var pendingReNotify: PendingReNotify? = null

    /**
     * Single unified pause/reminder loop job (UX round 4): wakes at
     * whichever comes first, the reminder fire time or the next paused
     * movement check, so the two never run as competing timers.
     */
    private var reminderLoopJob: Job? = null
    private var reNotifyArmSequence: Long = 0L
    private val reNotifyRandom: Random = Random.Default

    // Paused movement-check state (memory only; positions are never
    // persisted or sent anywhere). Guarded by [reNotifyLock].
    private var pauseBaselineFix: LocationFix? = null
    private var pauseBaselineStationId: String? = null
    private var pauseCandidateStationId: String? = null
    private var pauseConsecutiveCount: Int = 0
    private var nextMovementCheckAtMs: Long? = null
    private var movementPromptActive: Boolean = false
    private var lastMovementCheckFix: LocationFix? = null
    private var lastMovementCheckStationId: String? = null

    /** When the current nearest station became nearest (elapsed display). */
    @Volatile private var nearestStationSinceMs: Long = 0L
    private val targetAlertStates = ConcurrentHashMap<String, TargetStationAlertState>()

    @Volatile private var lastKnownTargetRadii: Map<String, Int?> = emptyMap()
    @Volatile private var lastNearestStationId: String? = null
    @Volatile private var currentSessionId: String = UUID.randomUUID().toString()
    @Volatile private var isAudioHardeningRestricted: Boolean = false
    @Volatile private var currentSettings: AppSettings = AppSettings()

    private val screenReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            when (intent?.action) {
                Intent.ACTION_SCREEN_OFF -> {
                    foregroundAppMonitor.onScreenOff()
                    overlayController.onScreenOff()
                    trackingStateHolder.update { it.copy(isSuppressedByForegroundApp = false) }
                }
                Intent.ACTION_SCREEN_ON -> overlayController.onScreenOn()
            }
        }
    }

    override fun onCreate() {
        super.onCreate()
        TrackingNotifications.ensureChannels(this)
        val filter = IntentFilter().apply {
            addAction(Intent.ACTION_SCREEN_OFF)
            addAction(Intent.ACTION_SCREEN_ON)
        }
        registerReceiver(screenReceiver, filter)
        screenReceiverRegistered = true
        serviceScope.launch {
            while (isActive) {
                try {
                    appSettingsDataStore.settings.collect { rawSettings ->
                        // Idempotent migration/clamp (legacy vibration fields,
                        // banner alpha/width) even if a writer stored
                        // un-normalized settings.
                        val settings = rawSettings.normalized()
                        currentSettings = settings
                        // Switching the re-notify mode OFF discards the
                        // pending timer immediately. Other interval changes
                        // apply from the next arm (see ReNotifyPolicy).
                        if (settings.reNotifyMode == ReNotifyMode.OFF) {
                            cancelPendingReNotify()
                        }
                        val stateNow = trackingStateHolder.snapshot.value.trackingState
                        if (stateNow == TrackingState.Paused &&
                            !settings.reNotifyDuringPause
                        ) {
                            // Turning pause-continuation OFF discards a
                            // timer that survived into the pause.
                            cancelPendingReNotify()
                        }
                        if (stateNow == TrackingState.Paused) {
                            synchronized(reNotifyLock) {
                                if (settings.pauseMovementCheckEnabled &&
                                    nextMovementCheckAtMs == null
                                ) {
                                    val snapshot = trackingStateHolder.snapshot.value
                                    pauseBaselineFix = snapshot.lastFix
                                    pauseBaselineStationId =
                                        snapshot.nearestStation?.station?.stationId
                                    nextMovementCheckAtMs = System.currentTimeMillis() +
                                        PauseMovementPolicy.checkIntervalSeconds(settings) * 1000L
                                } else if (!settings.pauseMovementCheckEnabled) {
                                    nextMovementCheckAtMs = null
                                    movementPromptActive = false
                                }
                            }
                            scheduleReminderLoop()
                        }
                        if (trackingStateHolder.snapshot.value.trackingState != TrackingState.Stopped) {
                            overlayController.syncMiniHud(this@TrackingForegroundService, settings)
                        }
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    delay(LocationRetryPolicy.MAX_DELAY_MS)
                }
            }
        }
        // Note: no idle VACUUM check here. A stopped service instance no longer
        // lingers (see decideTrackingCommand), so pending vacuum work is done
        // by the pause/stop prune paths; the persisted pending count in
        // DeviceLocalState survives until then.
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val command = when (intent?.action) {
            ACTION_START -> TrackingCommand.START
            ACTION_PAUSE -> TrackingCommand.PAUSE
            ACTION_RESUME -> TrackingCommand.RESUME
            ACTION_STOP -> TrackingCommand.STOP
            ACTION_REFRESH_FOREGROUND_CAPABILITY -> TrackingCommand.REFRESH
            ACTION_SPEAK_TEST -> TrackingCommand.SPEAK_TEST
            ACTION_DISMISS_MOVEMENT_PROMPT -> TrackingCommand.DISMISS_MOVEMENT_PROMPT
            else -> TrackingCommand.UNKNOWN
        }
        val trigger = parseStartTrigger(intent?.getStringExtra(EXTRA_START_TRIGGER))
        val decision = decideTrackingCommand(
            state = trackingStateHolder.snapshot.value.trackingState,
            command = command,
            startTriggerIsBoot = trigger == StartTrigger.BOOT_COMPLETED,
        )
        when (decision) {
            TrackingDecision.START_NEW -> startTracking(trigger)
            TrackingDecision.RESUME -> resumeTracking(
                // A fresh START from the activity/tile means the user is
                // present, so a boot audio restriction can be lifted. A plain
                // RESUME (notification/tile toggle) must not lift it.
                clearAudioRestriction = command == TrackingCommand.START &&
                    trigger != StartTrigger.BOOT_COMPLETED,
            )
            TrackingDecision.PAUSE -> pauseTracking()
            TrackingDecision.STOP -> stopTracking()
            TrackingDecision.REFRESH -> refreshForegroundCapability()
            TrackingDecision.DISMISS_MOVEMENT_PROMPT -> dismissMovementPrompt()
            TrackingDecision.SPEAK_TEST -> speakTest(
                intent?.getStringExtra(EXTRA_TEST_UTTERANCE)
                    ?: "moyorie の音声テストです。位置情報フォアグラウンドサービスから再生しています。",
            )
            TrackingDecision.IGNORE -> Unit
            TrackingDecision.IGNORE_AND_STOP_SELF -> {
                if (stopMaintenanceInFlight) {
                    // A stop is already finishing its prune/VACUUM and will
                    // stopSelf when done; killing the instance now would
                    // cancel that maintenance mid-flight.
                    return START_NOT_STICKY
                }
                sessionGate.advance()
                trackingStateHolder.update { it.copy(trackingState = TrackingState.Stopped) }
                requestTileRefresh()
                // stopSelf(startId): only stop if no newer command arrived.
                stopSelf(startId)
            }
        }
        return START_NOT_STICKY
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onDestroy() {
        sessionGate.advance()
        cancelPendingReNotify()
        clearPauseMovementCheck()
        locationStreamJob?.cancel()
        locationStreamJob = null
        if (screenReceiverRegistered) {
            runCatching { unregisterReceiver(screenReceiver) }
            screenReceiverRegistered = false
        }
        overlayController.detachAll(this)
        vibrationController.cancel()
        ttsController.shutdown()
        val snapshot = trackingStateHolder.snapshot.value
        if (snapshot.trackingState != TrackingState.Stopped) {
            // Destroyed without an explicit stop (e.g. system reclaim while
            // the process survives): the UI/Tile must not keep showing a
            // session that no longer exists.
            trackingStateHolder.update {
                TrackingUiSnapshot(
                    trackingState = TrackingState.Stopped,
                    lastError = snapshot.lastError,
                )
            }
        }
        requestTileRefresh()
        serviceScope.cancel()
        super.onDestroy()
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        overlayController.onConfigurationChanged(this)
    }

    override fun onLowMemory() {
        super.onLowMemory()
        overlayController.onLowMemory()
    }

    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        overlayController.onTrimMemory(level)
    }

    private fun startTracking(trigger: StartTrigger) {
        sessionGate.advance()
        cancelPendingReNotify()
        clearPauseMovementCheck()
        nearestStationSinceMs = 0L
        newStationDetectionTracker.reset()
        lastNearestNewStationState = null
        currentSessionId = UUID.randomUUID().toString()
        isAudioHardeningRestricted = trigger == StartTrigger.BOOT_COMPLETED

        val notification = TrackingNotifications.buildOngoingNotification(
            context = this,
            state = TrackingState.Running,
            nearest = null,
            isAudioHardeningRestricted = isAudioHardeningRestricted,
        )
        if (!promoteToForegroundSafely(notification)) {
            trackingStateHolder.update {
                TrackingUiSnapshot(
                    trackingState = TrackingState.Stopped,
                    lastError = "フォアグラウンドサービスの起動がOSに拒否されました",
                )
            }
            requestTileRefresh()
            stopSelf()
            return
        }

        trackingStateHolder.update {
            it.copy(
                trackingState = TrackingState.Running,
                startTrigger = trigger,
                isAudioHardeningRestricted = isAudioHardeningRestricted,
                lastError = null,
            )
        }
        // Show the HUD deterministically at start; the settings collector in
        // onCreate may have emitted before the state became Running.
        overlayController.syncMiniHud(this, currentSettings)
        requestTileRefresh()
        subscribeLocationStream()
    }

    private fun pauseTracking() {
        if (trackingStateHolder.snapshot.value.trackingState != TrackingState.Running) return
        // Per docs/03 §2: NEVER call stopForeground() on Pause; keep WIU, previous station, cooldowns, hysteresis.
        val pauseGeneration = sessionGate.advance()
        // Reminder during pause (opt-in): the pending timer keeps its
        // remaining time and fires while paused. Otherwise it is
        // discarded and re-armed by the first fix after Resume.
        val settings = currentSettings
        synchronized(reNotifyLock) {
            val pending = pendingReNotify
            if (pending != null && settings.reNotifyDuringPause &&
                settings.reNotifyMode != ReNotifyMode.OFF
            ) {
                pendingReNotify = pending.copy(
                    generation = pauseGeneration,
                    survivedPause = true,
                )
            } else {
                pendingReNotify = null
            }
            val snapshot = trackingStateHolder.snapshot.value
            pauseBaselineFix = snapshot.lastFix
            pauseBaselineStationId = snapshot.nearestStation?.station?.stationId
            pauseCandidateStationId = null
            pauseConsecutiveCount = 0
            movementPromptActive = false
            lastMovementCheckFix = null
            lastMovementCheckStationId = null
            nextMovementCheckAtMs = if (settings.pauseMovementCheckEnabled) {
                System.currentTimeMillis() +
                    PauseMovementPolicy.checkIntervalSeconds(settings) * 1000L
            } else {
                null
            }
        }
        scheduleReminderLoop()
        locationStreamJob?.cancel()
        locationStreamJob = null
        ttsController.stop()
        vibrationController.cancel()

        trackingStateHolder.update { it.copy(trackingState = TrackingState.Paused) }
        updateOngoingNotification(TrackingState.Paused, trackingStateHolder.snapshot.value.nearestStation)
        requestTileRefresh()

        serviceScope.launch {
            // Skip if resumed again before this runs: a Running-state vacuum
            // must go through the fix path, not race track inserts here.
            if (trackingStateHolder.snapshot.value.trackingState != TrackingState.Paused) return@launch
            pruneMaintenance(TrackingState.Paused, currentSettings)
        }
    }

    private fun resumeTracking(clearAudioRestriction: Boolean) {
        if (trackingStateHolder.snapshot.value.trackingState != TrackingState.Paused) return
        sessionGate.advance()
        synchronized(reNotifyLock) {
            nextMovementCheckAtMs = null
            pauseBaselineFix = null
            pauseBaselineStationId = null
            pauseCandidateStationId = null
            pauseConsecutiveCount = 0
            movementPromptActive = false
        }
        scheduleReminderLoop()
        if (clearAudioRestriction && isAudioHardeningRestricted) {
            isAudioHardeningRestricted = false
        }
        trackingStateHolder.update {
            it.copy(
                trackingState = TrackingState.Running,
                isAudioHardeningRestricted = isAudioHardeningRestricted,
                lastError = null,
            )
        }
        updateOngoingNotification(TrackingState.Running, trackingStateHolder.snapshot.value.nearestStation)
        overlayController.syncMiniHud(this, currentSettings)
        requestTileRefresh()
        subscribeLocationStream()
    }

    private fun stopTracking() {
        val state = trackingStateHolder.snapshot.value.trackingState
        if (state == TrackingState.Stopped) {
            stopSelf()
            return
        }
        val stopGeneration = sessionGate.advance()
        cancelPendingReNotify()
        clearPauseMovementCheck()
        nearestStationSinceMs = 0L
        locationStreamJob?.cancel()
        locationStreamJob = null
        cooldownTracker.reset()
        trackLogFilter.reset()
        newStationDetectionTracker.reset()
        lastNearestNewStationState = null
        vibrationController.cancel()
        targetAlertStates.clear()
        lastKnownTargetRadii = emptyMap()
        lastNearestStationId = null
        foregroundAppMonitor.onTrackingStopped()
        ttsController.stop()

        trackingStateHolder.update {
            TrackingUiSnapshot(trackingState = TrackingState.Stopped)
        }
        overlayController.detachAll(this)
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        requestTileRefresh()

        // Prune/VACUUM must finish before the instance dies, otherwise
        // onDestroy cancels it mid-flight. The foreground notification is
        // already removed above, so the user sees the stop immediately; the
        // (non-foreground) instance only lingers for the maintenance. If the
        // user restarts tracking meanwhile, the generation check keeps this
        // stale stop from killing the new session.
        stopMaintenanceInFlight = true
        serviceScope.launch {
            try {
                if (trackingStateHolder.snapshot.value.trackingState == TrackingState.Stopped) {
                    pruneMaintenance(TrackingState.Stopped, currentSettings)
                }
            } finally {
                stopMaintenanceInFlight = false
                if (sessionGate.isCurrent(stopGeneration) &&
                    trackingStateHolder.snapshot.value.trackingState == TrackingState.Stopped
                ) {
                    stopSelf()
                }
            }
        }
    }

    private fun refreshForegroundCapability() {
        if (trackingStateHolder.snapshot.value.trackingState == TrackingState.Stopped) return
        if (isAudioHardeningRestricted) {
            isAudioHardeningRestricted = false
            trackingStateHolder.update { it.copy(isAudioHardeningRestricted = false) }
            updateOngoingNotification(
                trackingStateHolder.snapshot.value.trackingState,
                trackingStateHolder.snapshot.value.nearestStation,
            )
        }
        // The user is in the activity again; overlay permission may have been
        // granted meanwhile, so re-sync the HUD as well.
        overlayController.syncMiniHud(this, currentSettings)
    }

    private fun speakTest(text: String) {
        if (isAudioHardeningRestricted) return
        ttsController.speak(text, currentSettings.ttsSpeechRate)
        trackingStateHolder.update { it.copy(lastTtsSpoken = text) }
    }

    private suspend fun pruneMaintenance(state: TrackingState, settings: AppSettings) {
        maintenanceMutex.withLock {
            try {
                trackLogMaintenanceManager.pruneAndMaybeVacuum(
                    retentionDays = settings.trackRetentionDays,
                    maxSizeMb = settings.trackMaxSizeMb,
                    trackingState = state,
                    nowMs = System.currentTimeMillis(),
                )
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                // Surface failures on the Running fix path via lastError;
                // pause/stop maintenance is best-effort (pending count is
                // persisted and retried at the next pause/stop).
                if (state == TrackingState.Running) throw e
            }
        }
    }

    private fun subscribeLocationStream() {
        locationStreamJob?.cancel()
        locationStreamJob = serviceScope.launch {
            var retryAttempt = 0
            while (isActive) {
                try {
                    appSettingsDataStore.settings
                        .map { LocationStreamConfig(it.minIntervalMs, it.minDistanceMeters) }
                        .distinctUntilChanged()
                        .collectLatest { streamConfig ->
                            // Each (re)subscription is a new generation: fix
                            // work from the previous config can no longer commit.
                            val token = sessionGate.advance()
                            retryAttempt = 0
                            collectLocationStream(streamConfig, token) { retryAttempt = 0 }
                        }
                    // The settings flow must never complete while Running.
                    throw IllegalStateException("設定ストリームが終了しました")
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    if (!isActive) break
                    onLocationStreamFailure(e)
                    delay(LocationRetryPolicy.delayMs(retryAttempt))
                    retryAttempt++
                }
            }
        }
    }

    private suspend fun collectLocationStream(
        streamConfig: LocationStreamConfig,
        token: Long,
        onFixReceived: () -> Unit,
    ) {
        locationSource.observeLocations(streamConfig).collect { fix ->
            onFixReceived()
            try {
                handleLocationFix(fix, token)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                // One bad fix (DB error, catalog swap race, ...) must not kill
                // the whole stream; surface it and keep tracking.
                if (sessionGate.isCurrent(token)) {
                    trackingStateHolder.update {
                        it.copy(lastError = e.message ?: "位置情報の処理に失敗しました")
                    }
                }
            }
        }
        // LocationSource contract: the flow only terminates with an error.
        // A normal completion is a silent stream death and is retried.
        throw IllegalStateException("位置情報ストリームが終了しました")
    }

    private fun onLocationStreamFailure(error: Exception) {
        val message = error.message ?: "位置情報を取得できません"
        trackingStateHolder.update { it.copy(lastError = message) }
        updateOngoingNotification(
            state = TrackingState.Running,
            nearest = trackingStateHolder.snapshot.value.nearestStation,
            errorMessage = message,
        )
        requestTileRefresh()
    }

    private suspend fun handleLocationFix(fix: LocationFix, token: Long) {
        if (!sessionGate.isCurrent(token)) return
        val settings = currentSettings
        val nowMs = System.currentTimeMillis()
        val grid = stationCatalogProvider.getOrLoadGrid()
        if (!sessionGate.isCurrent(token)) return
        if (grid.activeStations.isEmpty()) {
            trackingStateHolder.update {
                it.copy(lastError = "駅データが空のため最寄り駅を判定できません")
            }
            return
        }

        // Nearest-station judgment uses ONLY activeGrid (`is_ekimemo_active == 1`).
        // Default allows GPS warps (`autoFillAllowWarp == true`).
        val nearest = NearbyStationResolver.resolve(
            grid = grid,
            lat = fix.lat,
            lng = fix.lng,
            config = NearbyQueryConfig(
                limitType = NearbyLimitType.COUNT,
                count = 1,
                distanceMode = settings.distanceMode,
            ),
        ).firstOrNull() ?: return

        val station = nearest.station
        val existingAccess = userDao.getActiveAccess(station.stationId)
        if (!sessionGate.isCurrent(token)) return
        val isAccessedBefore = existingAccess != null
        // 赤新/黄新/今日新 classification from the pre-record access facts.
        // Detection is independent of auto-recording and the accuracy
        // filter below: with auto-record OFF or a filtered fix the station
        // is still detected (badge + vibration) but not recorded.
        val newStationState = NewStationClassifier.stateAt(existingAccess?.toAccessFacts(), nowMs)

        // Foreground app suppression affects audio/vibe/TTS only.
        val suppressed = settings.suppressWhenTargetAppForeground &&
            foregroundAppMonitor.isTargetAppForeground(settings.targetAppPackages, nowMs)

        // Independent track logging filter. The fix was received while
        // Running; persisting it even if a pause lands during the insert is
        // correct, unlike the user-visible side effects committed below.
        if (trackLogFilter.shouldRecord(fix, settings) && sessionGate.isCurrent(token)) {
            userDao.insertTrackPoints(
                listOf(
                    TrackPointEntity(
                        sessionId = currentSessionId,
                        recordedAt = fix.timeMs,
                        lat = fix.lat,
                        lng = fix.lng,
                        accuracyMeters = fix.accuracyMeters,
                        speedMps = fix.speedMps,
                        nearestStationId = station.stationId,
                    ),
                ),
            )
            pruneMaintenance(TrackingState.Running, settings)
        }

        // Auto-fill recording (warp allowed by default).
        val allowedByAccuracy = settings.autoFillAllowWarp ||
            fix.accuracyMeters <= settings.autoFillMaxAccuracyMeters
        var autoFilled = false
        if (settings.autoFillEnabled && allowedByAccuracy &&
            station.stationId != lastNearestStationId && sessionGate.isCurrent(token)
        ) {
            userDao.upsertAccess(
                stationId = station.stationId,
                eventTimestampMs = fix.timeMs,
                accessSource = AccessSource.AUTO,
                stationNameSnapshot = station.name,
                lineNameSnapshot = station.primaryLineName,
                latSnapshot = station.lat,
                lngSnapshot = station.lng,
                nowMs = nowMs,
            )
            autoFilled = true
        }
        if (!sessionGate.isCurrent(token)) return

        // Access state after auto-fill (channel/TTS filter). The badge
        // keeps the pre-record classification above, so a station this fix
        // just recorded still badges 赤新/黄新/今日新.
        val isAccessed = isAccessedBefore || autoFilled

        val targetCommits = evaluateTargetStationAlerts(
            fix,
            settings,
            nowMs,
            nearestStationId = station.stationId,
            nearestNewStationState = newStationState,
            nearestIsAccessedBefore = isAccessedBefore,
        )
        if (!sessionGate.isCurrent(token)) return

        // Single atomic commit of every user-visible side effect. If a
        // pause/stop advanced the generation while this fix was being
        // processed, nothing below runs.
        sessionGate.commitIfCurrent(token) {
            val stationChanged = lastNearestStationId != station.stationId
            if (stationChanged) {
                nearestStationSinceMs = nowMs
                newStationDetectionTracker.onNearestStationChanged()
            }
            lastNearestStationId = station.stationId
            lastNearestNewStationState = newStationState
            for (commit in targetCommits) {
                targetAlertStates[commit.stationId] = commit.evaluation.nextState
            }

            // Re-notify logic: evaluate per-station cooldown even when staying
            // at the same station (0 min = notify on every fix; >0 min =
            // re-notify once cooldown has elapsed).
            val stationNotificationFired =
                cooldownTracker.shouldNotify(station.stationId, nowMs, settings.reNotifyCooldownMinutes)
            var detectedNewStationEvent: NewStationEvent? = null
            if (stationNotificationFired) {
                cooldownTracker.recordNotified(station.stationId, nowMs)
                // Consume the detection once per stay/period. On a
                // same-station cooldown re-fire this re-classifies, so a
                // month/day boundary crossed while staying surfaces as
                // 黄新/今日新 instead of a plain re-notify.
                detectedNewStationEvent = newStationDetectionTracker.consume(
                    station.stationId,
                    newStationState,
                    nowMs,
                )
                TrackingNotifications.postStationNotification(
                    context = this,
                    nearest = nearest,
                    isAccessed = isAccessed,
                    distinctAccessNotification = settings.distinctAccessNotification,
                    silent = suppressed,
                    newStationState = newStationState,
                )
                if (settings.bannerOverlayEnabled) {
                    overlayController.showBanner(
                        serviceContext = this,
                        nearest = nearest,
                        isAccessed = isAccessed,
                        isTargetAlert = false,
                        durationSec = settings.bannerDurationSec,
                        backgroundColorHex = settings.bannerBackgroundColorHex,
                        newStationState = newStationState,
                        backgroundAlphaPercent = settings.bannerBackgroundAlphaPercent,
                        widthPercent = settings.bannerWidthPercent,
                    )
                }
                if (TtsSpeechPolicy.shouldSpeakNearestStation(
                        settings = settings,
                        isAccessed = isAccessed,
                        isAudioHardeningRestricted = isAudioHardeningRestricted,
                        isSuppressedByForegroundApp = suppressed,
                    )
                ) {
                    val utterance = TtsSpeechPolicy.formatStationUtterance(
                        stationName = station.name,
                        stationKana = station.nameKana,
                        preferKana = settings.ttsPreferKana,
                        isTargetAlert = false,
                        distanceMeters = nearest.displayDistanceMeters,
                    )
                    ttsController.speak(utterance, settings.ttsSpeechRate)
                    trackingStateHolder.update { it.copy(lastTtsSpoken = utterance) }
                }
            }

            // Re-notify timer: a station change re-arms even when the change
            // notification above was cooldown-suppressed; same-station fixes
            // keep the pending timer (see ReNotifyPolicy.decideOnFix).
            val pending = synchronized(reNotifyLock) { pendingReNotify }
            when (
                ReNotifyPolicy.decideOnFix(
                    mode = settings.reNotifyMode,
                    stationChanged = stationChanged,
                    newStationId = station.stationId,
                    pendingStationId = pending?.stationId,
                    pendingGeneration = pending?.generation,
                    currentGeneration = token,
                    pendingSurvivedPause = pending?.survivedPause == true,
                )
            ) {
                ReNotifyArmAction.ARM -> armReNotify(
                    stationId = station.stationId,
                    generation = token,
                    stationSinceMs = nearestStationSinceMs,
                    settings = settings,
                )
                ReNotifyArmAction.KEEP -> {
                    // Adopt the resume generation; remaining time is
                    // preserved via the absolute fire time.
                    synchronized(reNotifyLock) {
                        pendingReNotify = pendingReNotify?.copy(
                            generation = token,
                            survivedPause = false,
                        )
                    }
                }
                ReNotifyArmAction.CANCEL -> cancelPendingReNotify()
            }

            for (commit in targetCommits) {
                if (!commit.evaluation.shouldFire) continue
                val nearby = NearbyStation(
                    commit.station,
                    commit.distanceMeters,
                    commit.displayDistanceMeters,
                )
                TrackingNotifications.postTargetAlertNotification(
                    context = this,
                    nearest = nearby,
                    effectiveRadiusMeters = commit.effectiveRadiusMeters,
                    silent = suppressed,
                    newStationState = commit.newStationState,
                )
                if (settings.bannerOverlayEnabled) {
                    overlayController.showBanner(
                        serviceContext = this,
                        nearest = nearby,
                        isAccessed = commit.isAccessed,
                        isTargetAlert = true,
                        durationSec = settings.bannerDurationSec,
                        backgroundColorHex = settings.bannerBackgroundColorHex,
                        newStationState = commit.newStationState,
                        backgroundAlphaPercent = settings.bannerBackgroundAlphaPercent,
                        widthPercent = settings.bannerWidthPercent,
                    )
                }
                if (TtsSpeechPolicy.shouldSpeakTargetAlert(
                        settings = settings,
                        isAudioHardeningRestricted = isAudioHardeningRestricted,
                        isSuppressedByForegroundApp = suppressed,
                    )
                ) {
                    val utterance = TtsSpeechPolicy.formatStationUtterance(
                        stationName = commit.station.name,
                        stationKana = commit.station.nameKana,
                        preferKana = settings.ttsPreferKana,
                        isTargetAlert = true,
                        distanceMeters = commit.displayDistanceMeters,
                    )
                    ttsController.speak(utterance, settings.ttsSpeechRate)
                    trackingStateHolder.update { it.copy(lastTtsSpoken = utterance) }
                }
            }

            // Exactly one vibration event per fix: simultaneous target
            // approach / new-station detection / nearest change / cooldown
            // re-notify resolve to the highest priority only. Independent
            // of notification permission; master switch and foreground-app
            // suppression apply to every event (see VibrationController).
            VibrationEventSelector.forFix(
                targetAlertFired = targetCommits.any { it.evaluation.shouldFire },
                stationNotificationFired = stationNotificationFired,
                stationChanged = stationChanged,
                newStationEvent = detectedNewStationEvent,
            )?.let { event ->
                vibrationController.vibrate(event, settings, suppressed)
            }

            trackingStateHolder.update {
                it.copy(
                    nearestStation = nearest,
                    isNearestAccessed = isAccessed,
                    lastFix = fix,
                    isSuppressedByForegroundApp = suppressed,
                    lastError = null,
                )
            }
            updateOngoingNotification(TrackingState.Running, nearest)
        }
    }

    /**
     * Arms the single pending re-notify timer, replacing any previous one.
     * The interval is resolved (and, in RANDOM mode, drawn) at arm time, so
     * setting changes apply from the next arm and every repeat re-draws.
     * The timer lives in the service scope: Stop/kill discard it (Pause
     * only when pause-continuation is OFF) and nothing is persisted, so
     * a dead session never re-notifies a stale station.
     */
    private fun armReNotify(
        stationId: String,
        generation: Long,
        stationSinceMs: Long,
        settings: AppSettings,
    ) {
        val delaySeconds = ReNotifyPolicy.nextDelaySeconds(settings, reNotifyRandom)
        if (delaySeconds == null) {
            cancelPendingReNotify()
            return
        }
        synchronized(reNotifyLock) {
            val armId = ++reNotifyArmSequence
            pendingReNotify = PendingReNotify(
                armId = armId,
                stationId = stationId,
                generation = generation,
                stationSinceMs = stationSinceMs,
                delaySeconds = delaySeconds,
                fireAtMs = System.currentTimeMillis() + delaySeconds * 1000L,
            )
        }
        scheduleReminderLoop()
    }

    private fun cancelPendingReNotify() {
        synchronized(reNotifyLock) { pendingReNotify = null }
        scheduleReminderLoop()
    }

    private fun clearPauseMovementCheck() {
        synchronized(reNotifyLock) {
            nextMovementCheckAtMs = null
            pauseBaselineFix = null
            pauseBaselineStationId = null
            pauseCandidateStationId = null
            pauseConsecutiveCount = 0
            movementPromptActive = false
            lastMovementCheckFix = null
            lastMovementCheckStationId = null
        }
        scheduleReminderLoop()
    }

    /**
     * (Re)schedules the single unified loop job to wake at the earlier
     * of the reminder fire time and the next movement check.
     */
    private fun scheduleReminderLoop() {
        val wakeAtMs = synchronized(reNotifyLock) {
            reminderLoopJob?.cancel()
            reminderLoopJob = null
            listOfNotNull(pendingReNotify?.fireAtMs, nextMovementCheckAtMs)
                .minOrNull()
        } ?: return
        val delayMs = (wakeAtMs - System.currentTimeMillis()).coerceAtLeast(0L)
        val job = serviceScope.launch {
            delay(delayMs)
            onReminderLoopWake()
        }
        synchronized(reNotifyLock) { reminderLoopJob = job }
    }

    private suspend fun onReminderLoopWake() {
        val nowMs = System.currentTimeMillis()
        val state = trackingStateHolder.snapshot.value.trackingState
        val checkDue = synchronized(reNotifyLock) {
            nextMovementCheckAtMs?.let { it <= nowMs } == true
        }
        if (checkDue && state == TrackingState.Paused) {
            runPauseMovementCheck()
        }
        val pending = synchronized(reNotifyLock) { pendingReNotify }
        if (pending != null && pending.fireAtMs <= System.currentTimeMillis()) {
            onReNotifyTimerFired(pending.armId)
        }
        scheduleReminderLoop()
    }

    /**
     * One paused movement check: a single one-shot fix compared with
     * the pause baseline (memory only). Detection either auto-resumes
     * (opt-in) or posts a prompt notification sharing the reminder's
     * notification ID, so the two replace rather than stack.
     */
    private suspend fun runPauseMovementCheck() {
        val settings = currentSettings
        synchronized(reNotifyLock) {
            nextMovementCheckAtMs = System.currentTimeMillis() +
                PauseMovementPolicy.checkIntervalSeconds(settings) * 1000L
        }
        if (!settings.pauseMovementCheckEnabled) return
        val fix = locationSource.getCurrentLocation(10_000L) ?: return
        if (trackingStateHolder.snapshot.value.trackingState != TrackingState.Paused) {
            return
        }
        val grid = stationCatalogProvider.getOrLoadGrid()
        val nearest = if (grid.activeStations.isEmpty()) {
            null
        } else {
            NearbyStationResolver.resolve(
                grid = grid,
                lat = fix.lat,
                lng = fix.lng,
                config = NearbyQueryConfig(
                    limitType = NearbyLimitType.COUNT,
                    count = 1,
                    distanceMode = settings.distanceMode,
                ),
            ).firstOrNull()
        }
        val baseline = synchronized(reNotifyLock) { pauseBaselineFix }
        if (baseline == null) {
            // No fix at pause time: this check becomes the baseline.
            synchronized(reNotifyLock) {
                pauseBaselineFix = fix
                pauseBaselineStationId = nearest?.station?.stationId
                lastMovementCheckFix = fix
                lastMovementCheckStationId = nearest?.station?.stationId
            }
            return
        }
        val rawDistance = DistanceCalculators.geodesic.distanceMeters(
            baseline.lat, baseline.lng, fix.lat, fix.lng,
        )
        val (candidate, consecutive) = synchronized(reNotifyLock) {
            pauseCandidateStationId to pauseConsecutiveCount
        }
        val baselineStationId = synchronized(reNotifyLock) { pauseBaselineStationId }
        val result = PauseMovementPolicy.evaluate(
            rawDistanceMeters = rawDistance,
            baselineAccuracyMeters = baseline.accuracyMeters,
            fixAccuracyMeters = fix.accuracyMeters,
            thresholdMeters = settings.pauseMovementThresholdMeters,
            baselineStationId = baselineStationId,
            currentStationId = nearest?.station?.stationId,
            previousCandidateStationId = candidate,
            previousConsecutiveCount = consecutive,
        )
        synchronized(reNotifyLock) {
            pauseCandidateStationId = result.candidateStationId
            pauseConsecutiveCount = result.consecutiveStationChangeCount
            lastMovementCheckFix = fix
            lastMovementCheckStationId = nearest?.station?.stationId
        }
        if (!result.detected) return
        val nowMs = System.currentTimeMillis()
        val suppressed = settings.suppressWhenTargetAppForeground &&
            foregroundAppMonitor.isTargetAppForeground(settings.targetAppPackages, nowMs)
        if (settings.pauseMovementAutoResume) {
            // Normal resume path; stations passed while paused are not
            // recorded (stated in the setting description).
            resumeTracking(clearAudioRestriction = false)
            TrackingNotifications.postMovementResumedNotification(this, suppressed)
        } else {
            val alreadyPrompted = synchronized(reNotifyLock) { movementPromptActive }
            if (!alreadyPrompted) {
                synchronized(reNotifyLock) { movementPromptActive = true }
                TrackingNotifications.postMovementPromptNotification(
                    context = this,
                    nearest = nearest,
                    silent = suppressed,
                )
            }
        }
    }

    /** "このまま一時停止": re-baseline here so only further movement prompts. */
    private fun dismissMovementPrompt() {
        synchronized(reNotifyLock) {
            movementPromptActive = false
            pauseBaselineFix = lastMovementCheckFix ?: pauseBaselineFix
            pauseBaselineStationId =
                lastMovementCheckStationId ?: pauseBaselineStationId
            pauseCandidateStationId = null
            pauseConsecutiveCount = 0
        }
        TrackingNotifications.cancelStationNotification(this)
    }

    /**
     * Clears the pending record if it is still [armId]. A stale record
     * must not linger: decideOnFix would otherwise KEEP a timer that
     * already fired.
     */
    private fun clearPendingReNotifyIfArm(armId: Long) {
        synchronized(reNotifyLock) {
            if (pendingReNotify?.armId == armId) {
                pendingReNotify = null
            }
        }
    }

    private suspend fun onReNotifyTimerFired(armId: Long) {
        val pending = synchronized(reNotifyLock) {
            pendingReNotify?.takeIf { it.armId == armId }
        } ?: return
        val settings = currentSettings
        val snapshot = trackingStateHolder.snapshot.value
        val nearest = snapshot.nearestStation
        val isPaused = snapshot.trackingState == TrackingState.Paused
        val shouldFire = nearest != null && ReNotifyPolicy.shouldFire(
            mode = settings.reNotifyMode,
            isRunning = snapshot.trackingState == TrackingState.Running,
            pendingStationId = pending.stationId,
            currentNearestStationId = nearest.station.stationId,
            pendingGeneration = pending.generation,
            currentGeneration = sessionGate.current(),
            isPaused = isPaused,
            continueDuringPause = settings.reNotifyDuringPause,
        )
        if (!shouldFire || nearest == null) {
            clearPendingReNotifyIfArm(armId)
            return
        }

        val nowMs = System.currentTimeMillis()
        val suppressed = settings.suppressWhenTargetAppForeground &&
            foregroundAppMonitor.isTargetAppForeground(settings.targetAppPackages, nowMs)
        // Access state can change while staying (manual record/delete), so
        // re-read it instead of trusting the snapshot badge. Re-classify
        // at fire time: staying across a month/day boundary turns this
        // re-notify into a 黄新/今日新 detection.
        val access = userDao.getActiveAccess(pending.stationId)
        val isAccessed = access != null
        val newStationState = NewStationClassifier.stateAt(access?.toAccessFacts(), nowMs)

        val committed = sessionGate.commitIfCurrent(pending.generation) {
            // Re-check under the gate: fix commits update the nearest station
            // under the same lock, so this cannot race a station change.
            val currentNearest = trackingStateHolder.snapshot.value.nearestStation
            val stateNow = trackingStateHolder.snapshot.value.trackingState
            if (currentNearest?.station?.stationId != pending.stationId ||
                (stateNow != TrackingState.Running &&
                    !(stateNow == TrackingState.Paused && settings.reNotifyDuringPause))
            ) {
                clearPendingReNotifyIfArm(armId)
                return@commitIfCurrent
            }
            // Record into the cooldown tracker so a fix arriving right after
            // this re-notify does not immediately notify again.
            cooldownTracker.recordNotified(pending.stationId, nowMs)
            lastNearestNewStationState = newStationState
            TrackingNotifications.postReNotifyNotification(
                context = this,
                nearest = currentNearest,
                isAccessed = isAccessed,
                distinctAccessNotification = settings.distinctAccessNotification,
                silent = suppressed,
                elapsedMinutes = ReNotifyPolicy.elapsedMinutes(pending.stationSinceMs, nowMs),
                isPaused = stateNow == TrackingState.Paused,
                newStationState = newStationState,
            )
            // Re-classified detection (month/day boundary) outranks the
            // plain re-notify event; consumed once per stay/period so
            // later repeats fall back to RE_NOTIFY.
            val detected = newStationDetectionTracker.consume(
                pending.stationId,
                newStationState,
                nowMs,
            )
            vibrationController.vibrate(
                VibrationEventSelector.forReNotifyTimer(detected),
                settings,
                suppressed,
            )
            // Banner/TTS are suppressed while paused; vibration above
            // still plays (including month-boundary upgrade).
            if (settings.reNotifyWithBannerAndTts &&
                stateNow == TrackingState.Running
            ) {
                if (settings.bannerOverlayEnabled) {
                    overlayController.showBanner(
                        serviceContext = this,
                        nearest = currentNearest,
                        isAccessed = isAccessed,
                        isTargetAlert = false,
                        durationSec = settings.bannerDurationSec,
                        backgroundColorHex = settings.bannerBackgroundColorHex,
                        newStationState = newStationState,
                        backgroundAlphaPercent = settings.bannerBackgroundAlphaPercent,
                        widthPercent = settings.bannerWidthPercent,
                    )
                }
                if (TtsSpeechPolicy.shouldSpeakNearestStation(
                        settings = settings,
                        isAccessed = isAccessed,
                        isAudioHardeningRestricted = isAudioHardeningRestricted,
                        isSuppressedByForegroundApp = suppressed,
                    )
                ) {
                    val utterance = TtsSpeechPolicy.formatStationUtterance(
                        stationName = currentNearest.station.name,
                        stationKana = currentNearest.station.nameKana,
                        preferKana = settings.ttsPreferKana,
                        isTargetAlert = false,
                        distanceMeters = currentNearest.displayDistanceMeters,
                    )
                    ttsController.speak(utterance, settings.ttsSpeechRate)
                    trackingStateHolder.update { it.copy(lastTtsSpoken = utterance) }
                }
            }
            // Repeat while the same station stays nearest: re-arm with the
            // current settings (fresh random draw in RANDOM mode). If the
            // mode was switched OFF meanwhile, armReNotify cancels instead.
            armReNotify(
                stationId = pending.stationId,
                generation = pending.generation,
                stationSinceMs = pending.stationSinceMs,
                settings = currentSettings,
            )
        }
        if (committed == null) {
            clearPendingReNotifyIfArm(armId)
        }
    }

    private data class TargetAlertCommit(
        val stationId: String,
        val station: io.github.myurar1a.moyorie.core.model.Station,
        /** Judgment distance (mode-dependent) used for the radius check. */
        val distanceMeters: Double,
        /** Real distance for notification/banner/TTS display. */
        val displayDistanceMeters: Double,
        val effectiveRadiusMeters: Int,
        val evaluation: TargetAlertEvaluation,
        val isAccessed: Boolean,
        val newStationState: NewStationState?,
    )

    /**
     * Computes target-alert evaluations without applying them. Hysteresis
     * state is only mutated inside the generation-gated commit, so a fix that
     * is dropped by a pause/stop does not consume the entering edge.
     */
    private suspend fun evaluateTargetStationAlerts(
        fix: LocationFix,
        settings: AppSettings,
        nowMs: Long,
        // Pre-record classification of the nearest station: when the
        // target IS the nearest station, this fix may have just
        // auto-recorded it, so a fresh DB read would badge 済 instead of
        // 赤新/黄新/今日新.
        nearestStationId: String,
        nearestNewStationState: NewStationState,
        nearestIsAccessedBefore: Boolean,
    ): List<TargetAlertCommit> {
        val targets = userDao.getAllActiveTargets()
        reconcileTargetAlertStates(targets)
        if (targets.isEmpty()) return emptyList()

        val calc = DistanceCalculators.forMode(settings.distanceMode)
        val grid = stationCatalogProvider.getOrLoadGrid()
        val stationById = grid.activeStations.associateBy { it.stationId }

        val commits = ArrayList<TargetAlertCommit>()
        for (target in targets) {
            val station = stationById[target.stationId] ?: continue
            val effectiveRadius = target.alertRadiusMeters ?: settings.defaultTargetRadiusMeters
            val distance = calc.distanceMeters(fix.lat, fix.lng, station.lat, station.lng)
            val evaluation = TargetAlertEvaluator.evaluate(
                previous = targetAlertStates[target.stationId],
                alertEnabled = target.alertEnabled == 1,
                distanceMeters = distance,
                effectiveRadiusMeters = effectiveRadius,
                nowMs = nowMs,
            )
            // Badge facts are needed for the notification as well as the
            // banner, so fetch whenever the alert fires (except the
            // nearest station, whose pre-record facts are passed in).
            val isNearest = station.stationId == nearestStationId
            val access = if (evaluation.shouldFire && !isNearest) {
                userDao.getActiveAccess(station.stationId)
            } else {
                null
            }
            commits.add(
                TargetAlertCommit(
                    stationId = target.stationId,
                    station = station,
                    distanceMeters = distance,
                    displayDistanceMeters = DistanceCalculators.geodesic
                        .distanceMeters(fix.lat, fix.lng, station.lat, station.lng),
                    effectiveRadiusMeters = effectiveRadius,
                    evaluation = evaluation,
                    isAccessed = if (isNearest) nearestIsAccessedBefore else access != null,
                    newStationState = when {
                        !evaluation.shouldFire -> null
                        isNearest -> nearestNewStationState
                        else -> NewStationClassifier.stateAt(access?.toAccessFacts(), nowMs)
                    },
                ),
            )
        }
        return commits
    }

    /** Resets hysteresis state when a target station is deleted or its individual radius changes. */
    private fun reconcileTargetAlertStates(activeTargets: List<TargetStationEntity>) {
        val currentRadii = activeTargets.associate { it.stationId to it.alertRadiusMeters }
        val removed = lastKnownTargetRadii.keys - currentRadii.keys
        removed.forEach { targetAlertStates.remove(it) }
        for ((id, radius) in currentRadii) {
            val prevRadius = lastKnownTargetRadii[id]
            if (prevRadius != null && prevRadius != radius) {
                targetAlertStates.remove(id)
            }
        }
        lastKnownTargetRadii = currentRadii
    }

    private fun promoteToForegroundSafely(notification: android.app.Notification): Boolean {
        return try {
            // Primary policy: location-only foregroundServiceType.
            ServiceCompat.startForeground(
                this,
                TrackingNotifications.NOTIFICATION_ID_ONGOING,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION,
            )
            true
        } catch (e: ForegroundServiceStartNotAllowedException) {
            TrackingNotifications.postSystemAlert(this, "測位を開始できませんでした", "バックグラウンド起動制限により拒否されました: ${e.message}")
            false
        } catch (e: SecurityException) {
            TrackingNotifications.postSystemAlert(this, "測位権限が不足しています", "位置情報権限を確認してください: ${e.message}")
            false
        } catch (e: IllegalStateException) {
            TrackingNotifications.postSystemAlert(this, "測位サービスエラー", e.message ?: "サービスを開始できませんでした")
            false
        }
    }

    private fun updateOngoingNotification(
        state: TrackingState,
        nearest: NearbyStation?,
        errorMessage: String? = null,
    ) {
        if (!TrackingNotifications.canPostNotifications(this)) return
        val nm = ContextCompat.getSystemService(this, android.app.NotificationManager::class.java) ?: return
        nm.notify(
            TrackingNotifications.NOTIFICATION_ID_ONGOING,
            TrackingNotifications.buildOngoingNotification(
                context = this,
                state = state,
                nearest = nearest,
                isAudioHardeningRestricted = isAudioHardeningRestricted,
                errorMessage = errorMessage,
                newStationState = lastNearestNewStationState,
            ),
        )
    }

    /**
     * The Tile only re-reads state in `onStartListening`; without this the
     * tile keeps showing the pre-transition state until the QS panel is
     * reopened. The tile class lives in the app module, so it is addressed by
     * name to avoid a feature -> app dependency. The class name is the fixed
     * FQCN (not derived from `packageName`, which carries flavor suffixes
     * such as `.foss.direct` while the class name does not).
     */
    private fun requestTileRefresh() {
        runCatching {
            TileService.requestListeningState(
                this,
                ComponentName(packageName, "io.github.myurar1a.moyorie.TrackingTileService"),
            )
        }
    }

    companion object {
        const val ACTION_START = "io.github.myurar1a.moyorie.action.START"
        const val ACTION_PAUSE = "io.github.myurar1a.moyorie.action.PAUSE"
        const val ACTION_RESUME = "io.github.myurar1a.moyorie.action.RESUME"
        const val ACTION_STOP = "io.github.myurar1a.moyorie.action.STOP"
        const val ACTION_REFRESH_FOREGROUND_CAPABILITY = "io.github.myurar1a.moyorie.action.REFRESH_FOREGROUND_CAPABILITY"
        const val ACTION_SPEAK_TEST = "io.github.myurar1a.moyorie.action.SPEAK_TEST"
        const val ACTION_DISMISS_MOVEMENT_PROMPT =
            "io.github.myurar1a.moyorie.action.DISMISS_MOVEMENT_PROMPT"
        const val EXTRA_START_TRIGGER = "extra_start_trigger"
        const val EXTRA_TEST_UTTERANCE = "extra_test_utterance"

        fun createStartIntent(context: Context, trigger: StartTrigger): Intent =
            Intent(context, TrackingForegroundService::class.java).apply {
                action = ACTION_START
                putExtra(EXTRA_START_TRIGGER, trigger.name)
            }

        fun createActionIntent(context: Context, action: String): Intent =
            Intent(context, TrackingForegroundService::class.java).apply {
                this.action = action
            }

        fun startForegroundSafely(context: Context, trigger: StartTrigger): Boolean = try {
            ContextCompat.startForegroundService(context, createStartIntent(context, trigger))
            true
        } catch (e: ForegroundServiceStartNotAllowedException) {
            TrackingNotifications.postSystemAlert(context, "測位を開始できませんでした", e.message ?: "OSにより起動が制限されています")
            false
        } catch (e: SecurityException) {
            TrackingNotifications.postSystemAlert(context, "測位権限が不足しています", e.message ?: "位置情報権限を確認してください")
            false
        } catch (e: IllegalStateException) {
            TrackingNotifications.postSystemAlert(context, "測位サービスエラー", e.message ?: "サービスを開始できませんでした")
            false
        }

        private fun parseStartTrigger(raw: String?): StartTrigger =
            raw?.let { name -> StartTrigger.entries.firstOrNull { it.name == name } } ?: StartTrigger.USER_ACTIVITY
    }
}

/** Access facts for 赤新/黄新/今日新 classification (0 = unknown datetime). */
private fun StationAccessEntity.toAccessFacts(): AccessFacts =
    AccessFacts(firstAccessedAtMs = firstAccessedAt, lastAccessedAtMs = lastAccessedAt)
