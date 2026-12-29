package io.github.myurar1a.moyorie.feature.tracking

import android.app.ForegroundServiceStartNotAllowedException
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ServiceInfo
import android.content.res.Configuration
import android.os.IBinder
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import dagger.hilt.android.AndroidEntryPoint
import io.github.myurar1a.moyorie.core.database.preferences.AppSettingsDataStore
import io.github.myurar1a.moyorie.core.database.preferences.DeviceLocalStateDataSource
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
import io.github.myurar1a.moyorie.core.model.AccessSource
import io.github.myurar1a.moyorie.core.model.AppSettings
import io.github.myurar1a.moyorie.core.model.NearbyLimitType
import io.github.myurar1a.moyorie.core.model.NearbyStation
import io.github.myurar1a.moyorie.core.model.TrackingState
import io.github.myurar1a.moyorie.feature.tracking.overlay.OverlayController
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import javax.inject.Inject

/**
 * Single Source of Truth Foreground Service managing location tracking, nearest-station detection,
 * auto-fill recording, track logging, target-station hysteresis alerts, notifications, and TTS.
 *
 * Manifest declares `foregroundServiceType="location"` ONLY per docs/03 §2 primary strategy.
 * [StartTrigger] and [isAudioHardeningRestricted] are pre-wired so switching to
 * `location|mediaPlayback` dynamic gating later requires minimal diff if OEM tests demand it.
 */
@AndroidEntryPoint
class TrackingForegroundService : Service() {

    @Inject lateinit var locationSource: LocationSource
    @Inject lateinit var appSettingsDataStore: AppSettingsDataStore
    @Inject lateinit var deviceLocalStateDataSource: DeviceLocalStateDataSource
    @Inject lateinit var userDao: UserDao
    @Inject lateinit var trackLogMaintenanceManager: TrackLogMaintenanceManager
    @Inject lateinit var stationCatalogProvider: StationCatalogProvider
    @Inject lateinit var trackingStateHolder: TrackingStateHolder
    @Inject lateinit var foregroundAppMonitor: ForegroundAppMonitor
    @Inject lateinit var ttsController: TrackingTtsController
    @Inject lateinit var overlayController: OverlayController

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var locationStreamJob: Job? = null
    private var screenReceiverRegistered = false

    private val cooldownTracker = StationNotificationCooldownTracker()
    private val trackLogFilter = TrackLogFilter()
    private val targetAlertStates = ConcurrentHashMap<String, TargetStationAlertState>()
    private var lastKnownTargetRadii: Map<String, Int?> = emptyMap()
    private var lastNearestStationId: String? = null
    private var currentSessionId: String = UUID.randomUUID().toString()
    private var isAudioHardeningRestricted: Boolean = false
    private var currentSettings: AppSettings = AppSettings()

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
            appSettingsDataStore.settings.collect { settings ->
                currentSettings = settings
                if (trackingStateHolder.snapshot.value.trackingState != TrackingState.Stopped) {
                    overlayController.syncMiniHud(this@TrackingForegroundService, settings)
                }
            }
        }
        // Idle startup VACUUM check if pending count already exceeded 10,000.
        serviceScope.launch {
            val pending = deviceLocalStateDataSource.get().pendingVacuumDeletedTrackCount
            if (pending >= TrackLogMaintenanceManager.VACUUM_THRESHOLD_IDLE &&
                trackingStateHolder.snapshot.value.trackingState != TrackingState.Running
            ) {
                runCatching {
                    trackLogMaintenanceManager.pruneAndMaybeVacuum(
                        retentionDays = currentSettings.trackRetentionDays,
                        maxSizeMb = currentSettings.trackMaxSizeMb,
                        trackingState = TrackingState.Stopped,
                        nowMs = System.currentTimeMillis(),
                    )
                }
            }
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_START -> {
                val trigger = parseStartTrigger(intent.getStringExtra(EXTRA_START_TRIGGER))
                startTracking(trigger)
            }
            ACTION_PAUSE -> pauseTracking()
            ACTION_RESUME -> resumeTracking()
            ACTION_STOP -> stopTracking()
            ACTION_REFRESH_FOREGROUND_CAPABILITY -> refreshForegroundCapability()
            ACTION_SPEAK_TEST -> {
                val text = intent.getStringExtra(EXTRA_TEST_UTTERANCE)
                    ?: "モヨリーの音声テストです。位置情報フォアグラウンドサービスから再生しています。"
                if (!isAudioHardeningRestricted) {
                    ttsController.speak(text, currentSettings.ttsSpeechRate)
                    trackingStateHolder.update { it.copy(lastTtsSpoken = text) }
                }
            }
            else -> {
                if (trackingStateHolder.snapshot.value.trackingState == TrackingState.Stopped) {
                    startTracking(StartTrigger.USER_ACTIVITY)
                }
            }
        }
        return START_STICKY
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onDestroy() {
        locationStreamJob?.cancel()
        locationStreamJob = null
        if (screenReceiverRegistered) {
            runCatching { unregisterReceiver(screenReceiver) }
            screenReceiverRegistered = false
        }
        overlayController.detachAll(this)
        ttsController.shutdown()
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
                it.copy(
                    trackingState = TrackingState.Stopped,
                    lastError = "フォアグラウンドサービスの起動がOSに拒否されました",
                )
            }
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
        subscribeLocationStream()
    }

    private fun pauseTracking() {
        // Per docs/03 §2: NEVER call stopForeground() on Pause; keep WIU, previous station, cooldowns, hysteresis.
        locationStreamJob?.cancel()
        locationStreamJob = null

        trackingStateHolder.update { it.copy(trackingState = TrackingState.Paused) }
        updateOngoingNotification(TrackingState.Paused, trackingStateHolder.snapshot.value.nearestStation)

        serviceScope.launch {
            runCatching {
                trackLogMaintenanceManager.pruneAndMaybeVacuum(
                    retentionDays = currentSettings.trackRetentionDays,
                    maxSizeMb = currentSettings.trackMaxSizeMb,
                    trackingState = TrackingState.Paused,
                    nowMs = System.currentTimeMillis(),
                )
            }
        }
    }

    private fun resumeTracking() {
        if (trackingStateHolder.snapshot.value.trackingState == TrackingState.Stopped) {
            startTracking(StartTrigger.USER_ACTIVITY)
            return
        }
        trackingStateHolder.update { it.copy(trackingState = TrackingState.Running) }
        updateOngoingNotification(TrackingState.Running, trackingStateHolder.snapshot.value.nearestStation)
        subscribeLocationStream()
    }

    private fun stopTracking() {
        locationStreamJob?.cancel()
        locationStreamJob = null
        cooldownTracker.reset()
        trackLogFilter.reset()
        targetAlertStates.clear()
        lastKnownTargetRadii = emptyMap()
        lastNearestStationId = null
        foregroundAppMonitor.onScreenOff()
        ttsController.stop()

        trackingStateHolder.update {
            TrackingUiSnapshot(trackingState = TrackingState.Stopped)
        }

        serviceScope.launch {
            runCatching {
                trackLogMaintenanceManager.pruneAndMaybeVacuum(
                    retentionDays = currentSettings.trackRetentionDays,
                    maxSizeMb = currentSettings.trackMaxSizeMb,
                    trackingState = TrackingState.Stopped,
                    nowMs = System.currentTimeMillis(),
                )
            }
        }
        overlayController.detachAll(this)
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    private fun refreshForegroundCapability() {
        if (isAudioHardeningRestricted &&
            trackingStateHolder.snapshot.value.trackingState != TrackingState.Stopped
        ) {
            isAudioHardeningRestricted = false
            trackingStateHolder.update { it.copy(isAudioHardeningRestricted = false) }
            updateOngoingNotification(
                trackingStateHolder.snapshot.value.trackingState,
                trackingStateHolder.snapshot.value.nearestStation,
            )
        }
    }

    private fun subscribeLocationStream() {
        locationStreamJob?.cancel()
        locationStreamJob = serviceScope.launch {
            appSettingsDataStore.settings
                .map { LocationStreamConfig(it.minIntervalMs, it.minDistanceMeters) }
                .distinctUntilChanged()
                .collectLatest { streamConfig ->
                    locationSource.observeLocations(streamConfig)
                        .catch { err ->
                            trackingStateHolder.update { it.copy(lastError = err.message) }
                        }
                        .collect { fix ->
                            handleLocationFix(fix)
                        }
                }
        }
    }

    private suspend fun handleLocationFix(fix: LocationFix) {
        val settings = currentSettings
        val nowMs = System.currentTimeMillis()
        val grid = stationCatalogProvider.getOrLoadGrid()
        if (grid.activeStations.isEmpty()) return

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
        val isAccessed = existingAccess != null

        // Foreground app suppression affects audio/vibe/TTS only.
        val suppressed = settings.suppressWhenTargetAppForeground &&
            foregroundAppMonitor.isTargetAppForeground(settings.targetAppPackages, nowMs)

        // Independent track logging filter.
        if (trackLogFilter.shouldRecord(fix, settings)) {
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
            trackLogMaintenanceManager.pruneAndMaybeVacuum(
                retentionDays = settings.trackRetentionDays,
                maxSizeMb = settings.trackMaxSizeMb,
                trackingState = TrackingState.Running,
                nowMs = nowMs,
            )
        }

        // Auto-fill recording (warp allowed by default).
        val allowedByAccuracy = settings.autoFillAllowWarp ||
            fix.accuracyMeters <= settings.autoFillMaxAccuracyMeters
        if (settings.autoFillEnabled && allowedByAccuracy && station.stationId != lastNearestStationId) {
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
        }

        val stationChanged = station.stationId != lastNearestStationId
        if (stationChanged) {
            lastNearestStationId = station.stationId
            if (cooldownTracker.shouldNotify(station.stationId, nowMs, settings.reNotifyCooldownMinutes)) {
                cooldownTracker.recordNotified(station.stationId, nowMs)
                TrackingNotifications.postStationNotification(
                    context = this,
                    nearest = nearest,
                    isAccessed = isAccessed,
                    distinctAccessNotification = settings.distinctAccessNotification,
                    silent = suppressed,
                )
                if (settings.bannerOverlayEnabled) {
                    overlayController.showBanner(
                        serviceContext = this,
                        nearest = nearest,
                        isAccessed = isAccessed,
                        isTargetAlert = false,
                        durationSec = settings.bannerDurationSec,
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
                        distanceMeters = nearest.distanceMeters,
                    )
                    ttsController.speak(utterance, settings.ttsSpeechRate)
                    trackingStateHolder.update { it.copy(lastTtsSpoken = utterance) }
                }
            }
        }

        evaluateTargetStationAlerts(fix, settings, suppressed, nowMs)

        trackingStateHolder.update {
            it.copy(
                nearestStation = nearest,
                isNearestAccessed = isAccessed || (settings.autoFillEnabled && allowedByAccuracy),
                lastFix = fix,
                isSuppressedByForegroundApp = suppressed,
                lastError = null,
            )
        }
        updateOngoingNotification(TrackingState.Running, nearest)
    }

    private suspend fun evaluateTargetStationAlerts(
        fix: LocationFix,
        settings: AppSettings,
        suppressed: Boolean,
        nowMs: Long,
    ) {
        val targets = userDao.getAllActiveTargets()
        reconcileTargetAlertStates(targets)
        if (targets.isEmpty()) return

        val calc = DistanceCalculators.forMode(settings.distanceMode)
        val grid = stationCatalogProvider.getOrLoadGrid()
        val stationById = grid.activeStations.associateBy { it.stationId }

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
            targetAlertStates[target.stationId] = evaluation.nextState
            if (evaluation.shouldFire) {
                val nearby = NearbyStation(station, distance)
                TrackingNotifications.postTargetAlertNotification(
                    context = this,
                    nearest = nearby,
                    effectiveRadiusMeters = effectiveRadius,
                    silent = suppressed,
                )
                if (settings.bannerOverlayEnabled) {
                    overlayController.showBanner(
                        serviceContext = this,
                        nearest = nearby,
                        isAccessed = userDao.getActiveAccess(station.stationId) != null,
                        isTargetAlert = true,
                        durationSec = settings.bannerDurationSec,
                    )
                }
                if (TtsSpeechPolicy.shouldSpeakTargetAlert(
                        settings = settings,
                        isAudioHardeningRestricted = isAudioHardeningRestricted,
                        isSuppressedByForegroundApp = suppressed,
                    )
                ) {
                    val utterance = TtsSpeechPolicy.formatStationUtterance(
                        stationName = station.name,
                        stationKana = station.nameKana,
                        preferKana = settings.ttsPreferKana,
                        isTargetAlert = true,
                        distanceMeters = distance,
                    )
                    ttsController.speak(utterance, settings.ttsSpeechRate)
                    trackingStateHolder.update { it.copy(lastTtsSpoken = utterance) }
                }
            }
        }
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

    private fun updateOngoingNotification(state: TrackingState, nearest: NearbyStation?) {
        if (!TrackingNotifications.canPostNotifications(this)) return
        val nm = ContextCompat.getSystemService(this, android.app.NotificationManager::class.java) ?: return
        nm.notify(
            TrackingNotifications.NOTIFICATION_ID_ONGOING,
            TrackingNotifications.buildOngoingNotification(
                context = this,
                state = state,
                nearest = nearest,
                isAudioHardeningRestricted = isAudioHardeningRestricted,
            ),
        )
    }

    companion object {
        const val ACTION_START = "io.github.myurar1a.moyorie.action.START"
        const val ACTION_PAUSE = "io.github.myurar1a.moyorie.action.PAUSE"
        const val ACTION_RESUME = "io.github.myurar1a.moyorie.action.RESUME"
        const val ACTION_STOP = "io.github.myurar1a.moyorie.action.STOP"
        const val ACTION_REFRESH_FOREGROUND_CAPABILITY = "io.github.myurar1a.moyorie.action.REFRESH_FOREGROUND_CAPABILITY"
        const val ACTION_SPEAK_TEST = "io.github.myurar1a.moyorie.action.SPEAK_TEST"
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
