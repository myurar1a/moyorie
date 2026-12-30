package io.github.myurar1a.moyorie.feature.tracking.overlay

import android.content.ComponentCallbacks2
import android.content.Context
import android.content.Intent
import android.graphics.Color as AndroidColor
import android.graphics.PixelFormat
import android.provider.Settings
import android.view.ContextThemeWrapper
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowInsets
import android.view.WindowManager
import android.widget.FrameLayout
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Badge
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.setViewTreeLifecycleOwner
import androidx.lifecycle.setViewTreeViewModelStoreOwner
import androidx.savedstate.setViewTreeSavedStateRegistryOwner
import io.github.myurar1a.moyorie.core.database.preferences.DeviceLocalStateDataSource
import io.github.myurar1a.moyorie.core.map.MapLibreInitializer
import io.github.myurar1a.moyorie.core.map.MiniMapLifecycleBridge
import io.github.myurar1a.moyorie.core.map.MiniMapViewAdapter
import io.github.myurar1a.moyorie.core.map.MiniRadarCanvas
import io.github.myurar1a.moyorie.core.map.R as MapR
import io.github.myurar1a.moyorie.core.map.StationPinKind
import io.github.myurar1a.moyorie.core.map.toMapPin
import io.github.myurar1a.moyorie.core.model.AppSettings
import io.github.myurar1a.moyorie.core.model.BannerColorPolicy
import io.github.myurar1a.moyorie.core.model.DeviceLocalState
import io.github.myurar1a.moyorie.core.model.GeoPoint
import io.github.myurar1a.moyorie.core.model.MiniHudTapAction
import io.github.myurar1a.moyorie.core.model.NearbyStation
import io.github.myurar1a.moyorie.core.model.NewStationClassifier
import io.github.myurar1a.moyorie.core.model.NewStationState
import io.github.myurar1a.moyorie.core.model.TrackingState
import io.github.myurar1a.moyorie.feature.tracking.AppDisplayStateHolder
import io.github.myurar1a.moyorie.feature.tracking.TrackingNotifications
import io.github.myurar1a.moyorie.feature.tracking.TrackingStateHolder
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.maplibre.android.camera.CameraPosition
import org.maplibre.android.camera.CameraUpdateFactory
import org.maplibre.android.geometry.LatLng
import org.maplibre.android.maps.MapLibreMapOptions
import org.maplibre.android.maps.MapView
import org.maplibre.android.maps.Style
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.math.abs

data class BannerPayload(
    val stationName: String,
    val primaryLineName: String,
    val extraLineCount: Int,
    /** Real distance for display ([NearbyStation.displayDistanceMeters]). */
    val distanceMeters: Double,
    val isAccessed: Boolean,
    val isTargetAlert: Boolean,
    /** 赤新/黄新/今日新/済 classification badge; null = accessed wording. */
    val newStationState: NewStationState? = null,
)

/**
 * Mini HUD availability gate (UX round 3): the HUD is temporarily
 * unavailable, so it must not show even when a saved
 * [AppSettings.miniHudEnabled] is true. The saved setting value is kept
 * untouched; the settings UI greys the toggle out separately. Flip this
 * back to true to re-enable display without a settings migration.
 */
const val MINI_HUD_AVAILABLE: Boolean = false

/** Pure banner width / background-alpha resolution from settings. */
object BannerLayoutPolicy {
    /** Banner window width in px: [widthPercent] (50..100) of screen width. */
    fun widthPx(screenWidthPx: Int, widthPercent: Int): Int =
        (screenWidthPx.coerceAtLeast(0) * widthPercent.coerceIn(50, 100) / 100)
            .coerceAtLeast(1)

    /** Background alpha fraction for [alphaPercent] (20..100). Text stays opaque. */
    fun backgroundAlpha(alphaPercent: Int): Float =
        alphaPercent.coerceIn(20, 100) / 100f
}

/**
 * Manages the 3-stage overlay windows from [io.github.myurar1a.moyorie.feature.tracking.TrackingForegroundService]:
 * 1. Banner overlay (NO fallback to heads-up notification when `canDrawOverlays == false`!)
 * 2. Persistent Mini HUD (draggable, edge-snapping, alpha, collapse pill)
 * 3. Tap-expanded mini radar (Canvas) OR MapLibre `textureMode(true)` map guarded by [MiniMapLifecycleBridge].
 *
 * Every overlay `ComposeView` and `MapView` is wrapped with `ContextThemeWrapper(ctx, R.style.Theme_Moyorie)`.
 */
@Singleton
class OverlayController @Inject constructor(
    private val trackingStateHolder: TrackingStateHolder,
    private val deviceLocalStateDataSource: DeviceLocalStateDataSource,
    private val appDisplayStateHolder: AppDisplayStateHolder,
) {
    private val mainScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    /**
     * Serializes every overlay window operation. Main-dispatcher launches
     * alone do NOT serialize: `syncMiniHud` suspends on the DataStore read
     * between its "already showing" check and `addView`, so two syncs (or a
     * sync racing `detachAll`) could both add a HUD, or re-add one after a
     * stop. Holding this mutex across the whole operation makes
     * check-then-add and detach atomic with respect to each other.
     */
    private val overlayMutex = Mutex()
    private var bannerToken: Long = 0L

    private var bannerView: ComposeView? = null
    private var bannerOwner: OverlayLifecycleOwner? = null
    private var bannerDismissJob: Job? = null

    private var hudView: ComposeView? = null
    private var hudParams: WindowManager.LayoutParams? = null
    private var hudOwner: OverlayLifecycleOwner? = null
    private var hudExpanded = MutableStateFlow(false)
    private var hudSettings = MutableStateFlow(AppSettings())

    /** Last service context seen, for dismissing a visible banner on suppression. */
    @Volatile
    private var lastServiceContext: Context? = null

    init {
        // Foreground + (fullscreen or explore tab) suppresses the banner
        // (see BannerSuppressionPolicy). Dismiss an already-visible banner when
        // suppression turns on; new banners are gated in showBanner.
        mainScope.launch {
            appDisplayStateHolder.state
                .map { it.shouldSuppressBanner }
                .distinctUntilChanged()
                .collect { suppress ->
                    if (!suppress) return@collect
                    val context = lastServiceContext ?: return@collect
                    val wm = ContextCompat.getSystemService(context, WindowManager::class.java)
                        ?: return@collect
                    overlayMutex.withLock {
                        if (bannerView != null) {
                            bannerToken++
                            removeBanner(wm)
                        }
                    }
                }
        }
    }

    private var miniMapContainer: FrameLayout? = null
    private var miniMapView: MapView? = null
    private var miniMapBridge: MiniMapLifecycleBridge? = null
    private var miniMapOwner: OverlayLifecycleOwner? = null

    fun canDrawOverlays(context: Context): Boolean = Settings.canDrawOverlays(context)

    fun showBanner(
        serviceContext: Context,
        nearest: NearbyStation,
        isAccessed: Boolean,
        isTargetAlert: Boolean,
        durationSec: Int,
        // "#RRGGBB" banner background; null = theme default surface.
        // Callers pass AppSettings.bannerBackgroundColorHex.
        backgroundColorHex: String? = null,
        newStationState: NewStationState? = null,
        // AppSettings.bannerBackgroundAlphaPercent / bannerWidthPercent.
        backgroundAlphaPercent: Int = 100,
        widthPercent: Int = 100,
    ) {
        lastServiceContext = serviceContext
        // Strict rule: when overlay permission is missing, do NOT fall back to heads-up notification.
        if (!canDrawOverlays(serviceContext)) return
        // Foreground + (fullscreen or explore tab): the explore map already
        // shows the nearest station. This suppresses display; it never reroutes the
        // banner to a heads-up notification (separate rule, docs/04 2.2).
        if (appDisplayStateHolder.shouldSuppressBanner()) return
        val wm = ContextCompat.getSystemService(serviceContext, WindowManager::class.java) ?: return

        val payload = BannerPayload(
            stationName = nearest.station.name,
            primaryLineName = nearest.station.primaryLineName,
            extraLineCount = (nearest.station.lineCount - 1).coerceAtLeast(0),
            distanceMeters = nearest.displayDistanceMeters,
            isAccessed = isAccessed,
            isTargetAlert = isTargetAlert,
            newStationState = newStationState,
        )

        mainScope.launch {
            overlayMutex.withLock {
                // A banner queued just before a pause/stop must not appear
                // after it; re-check the authoritative state at execution.
                if (trackingStateHolder.snapshot.value.trackingState != TrackingState.Running) {
                    return@withLock
                }
                // Same for entering foreground fullscreen / explore tab while queued.
                if (appDisplayStateHolder.shouldSuppressBanner()) {
                    return@withLock
                }
                removeBanner(wm)
                val token = ++bannerToken
                val themed = ContextThemeWrapper(serviceContext, MapR.style.Theme_Moyorie)
                val owner = OverlayLifecycleOwner()
                owner.moveTo(Lifecycle.State.RESUMED)
                val view = ComposeView(themed).apply {
                    setViewTreeLifecycleOwner(owner)
                    setViewTreeViewModelStoreOwner(owner)
                    setViewTreeSavedStateRegistryOwner(owner)
                    setContent {
                        MaterialTheme {
                            BannerCard(
                                payload = payload,
                                backgroundColorHex = backgroundColorHex,
                                backgroundAlphaPercent = backgroundAlphaPercent,
                                onDismiss = { dismissBanner(wm, token) },
                            )
                        }
                    }
                }
                // Width is a percent of the screen width (50..100),
                // centered horizontally by the gravity below.
                val screenWidthPx = wm.currentWindowMetrics.bounds.width()
                val params = WindowManager.LayoutParams(
                    BannerLayoutPolicy.widthPx(screenWidthPx, widthPercent),
                    WindowManager.LayoutParams.WRAP_CONTENT,
                    WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                    WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                    PixelFormat.TRANSLUCENT,
                ).apply {
                    gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
                    y = (computeSafeRect(wm).top + 16).coerceAtLeast(16)
                }
                try {
                    wm.addView(view, params)
                } catch (_: Exception) {
                    owner.moveTo(Lifecycle.State.DESTROYED)
                    return@withLock
                }
                bannerView = view
                bannerOwner = owner
                bannerDismissJob = mainScope.launch {
                    delay(durationSec.coerceIn(1, 15) * 1_000L)
                    dismissBanner(wm, token)
                }
            }
        }
    }

    private fun dismissBanner(wm: WindowManager, token: Long) {
        mainScope.launch {
            overlayMutex.withLock {
                // Only the banner that scheduled this dismissal may be
                // removed; a newer banner must survive an old timer.
                if (token == bannerToken) removeBanner(wm)
            }
        }
    }

    fun syncMiniHud(serviceContext: Context, settings: AppSettings) {
        val wm = ContextCompat.getSystemService(serviceContext, WindowManager::class.java) ?: return
        mainScope.launch {
            overlayMutex.withLock {
                hudSettings.value = settings
                // Re-check at execution time: a settings emission that raced
                // a stop must not resurrect the HUD after detachAll.
                if (trackingStateHolder.snapshot.value.trackingState == TrackingState.Stopped ||
                    !MINI_HUD_AVAILABLE || !settings.miniHudEnabled || !canDrawOverlays(serviceContext)
                ) {
                    removeMiniHud(wm)
                    return@withLock
                }
                if (hudView != null) {
                    applyClampedHudLayout(wm)
                    return@withLock
                }
                val local = deviceLocalStateDataSource.get()
                val themed = ContextThemeWrapper(serviceContext, MapR.style.Theme_Moyorie)
                val owner = OverlayLifecycleOwner()
                owner.moveTo(Lifecycle.State.RESUMED)
                val view = ComposeView(themed).apply {
                    setViewTreeLifecycleOwner(owner)
                    setViewTreeViewModelStoreOwner(owner)
                    setViewTreeSavedStateRegistryOwner(owner)
                    setContent {
                        val snapshot by trackingStateHolder.snapshot.collectAsState()
                        val currentSettings by hudSettings.collectAsState()
                        val expanded by hudExpanded.collectAsState()
                        val localState by deviceLocalStateDataSource.state.collectAsState(initial = local)
                        MaterialTheme {
                            MiniHudCard(
                                nearest = snapshot.nearestStation,
                                lastFix = snapshot.lastFix,
                                isNearestAccessed = snapshot.isNearestAccessed,
                                collapsed = localState.miniHudCollapsed,
                                expanded = expanded,
                                alpha = currentSettings.miniHudAlpha,
                                onToggleCollapse = {
                                    mainScope.launch {
                                        deviceLocalStateDataSource.updateHudPosition(
                                            anchorEdge = localState.miniHudAnchorEdge,
                                            posXRatio = localState.miniHudPosXRatio,
                                            posYRatio = localState.miniHudPosYRatio,
                                            collapsed = !localState.miniHudCollapsed,
                                        )
                                        applyClampedHudLayout(wm)
                                    }
                                },
                                onTapBody = {
                                    handleHudTap(serviceContext, wm, currentSettings)
                                },
                            )
                        }
                    }
                }

                val safe = computeSafeRect(wm)
                val initialLayout = OverlayGeometry.computeClampedHudPosition(safe, 420, 160, local)
                val params = WindowManager.LayoutParams(
                    WindowManager.LayoutParams.WRAP_CONTENT,
                    WindowManager.LayoutParams.WRAP_CONTENT,
                    WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                    WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
                    PixelFormat.TRANSLUCENT,
                ).apply {
                    gravity = Gravity.TOP or Gravity.START
                    x = initialLayout.x
                    y = initialLayout.y
                }

                attachDragHandler(view, params, wm)
                try {
                    wm.addView(view, params)
                    hudView = view
                    hudParams = params
                    hudOwner = owner
                } catch (_: Exception) {
                    // Leave hudView null so the next sync retries; do not
                    // leak a RESUMED lifecycle owner for a view never added.
                    owner.moveTo(Lifecycle.State.DESTROYED)
                }
            }
        }
    }

    fun onScreenOff() {
        mainScope.launch {
            overlayMutex.withLock {
                bannerOwner?.moveTo(Lifecycle.State.CREATED)
                hudOwner?.moveTo(Lifecycle.State.CREATED)
                // Funnel screen-off strictly through OverlayLifecycleOwner -> MiniMapLifecycleBridge!
                miniMapOwner?.moveTo(Lifecycle.State.CREATED)
            }
        }
    }

    fun onScreenOn() {
        mainScope.launch {
            overlayMutex.withLock {
                bannerOwner?.moveTo(Lifecycle.State.RESUMED)
                hudOwner?.moveTo(Lifecycle.State.RESUMED)
                miniMapOwner?.moveTo(Lifecycle.State.RESUMED)
            }
        }
    }

    fun onConfigurationChanged(serviceContext: Context) {
        val wm = ContextCompat.getSystemService(serviceContext, WindowManager::class.java) ?: return
        mainScope.launch { overlayMutex.withLock { applyClampedHudLayout(wm) } }
    }

    fun onLowMemory() {
        miniMapBridge?.onLowMemory()
    }

    fun onTrimMemory(level: Int) {
        if (level >= ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW) {
            miniMapBridge?.onLowMemory()
        }
    }

    fun detachAll(serviceContext: Context) {
        val wm = ContextCompat.getSystemService(serviceContext, WindowManager::class.java) ?: return
        mainScope.launch {
            overlayMutex.withLock {
                bannerToken++
                removeBanner(wm)
                removeMiniMapOverlay(wm)
                removeMiniHud(wm)
            }
        }
    }

    private fun handleHudTap(serviceContext: Context, wm: WindowManager, settings: AppSettings) {
        when (settings.miniHudTapAction) {
            MiniHudTapAction.OPEN_APP -> {
                val launch = serviceContext.packageManager.getLaunchIntentForPackage(serviceContext.packageName)
                    ?.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                if (launch != null) serviceContext.startActivity(launch)
            }
            MiniHudTapAction.EXPAND_RADAR -> {
                hudExpanded.value = !hudExpanded.value
                removeMiniMapOverlay(wm)
            }
            MiniHudTapAction.EXPAND_MAPLIBRE -> {
                if (miniMapContainer != null) {
                    removeMiniMapOverlay(wm)
                } else {
                    showMiniMapLibreOverlay(serviceContext, wm, settings)
                }
            }
        }
    }

    private fun showMiniMapLibreOverlay(
        serviceContext: Context,
        wm: WindowManager,
        settings: AppSettings,
    ) {
        if (!canDrawOverlays(serviceContext)) return
        val themed = ContextThemeWrapper(serviceContext, MapR.style.Theme_Moyorie)
        MapLibreInitializer.ensureInitialized(themed)

        val owner = OverlayLifecycleOwner()
        val options = MapLibreMapOptions.createFromAttributes(themed).textureMode(true)
        val mapView = MapView(themed, options)

        // Black-flash cover overlay faded out once style finishes loading.
        val coverOverlay = View(themed).apply {
            setBackgroundColor(AndroidColor.parseColor("#FF263238"))
        }
        val container = FrameLayout(themed).apply {
            setViewTreeLifecycleOwner(owner)
            setViewTreeViewModelStoreOwner(owner)
            setViewTreeSavedStateRegistryOwner(owner)
            addView(mapView, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))
            addView(coverOverlay, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))
        }

        val bridge = MiniMapLifecycleBridge(
            object : MiniMapViewAdapter {
                override fun onCreate() = mapView.onCreate(null)
                override fun onStart() = mapView.onStart()
                override fun onResume() = mapView.onResume()
                override fun onPause() = mapView.onPause()
                override fun onStop() = mapView.onStop()
                override fun onDestroy() = mapView.onDestroy()
                override fun onLowMemory() = mapView.onLowMemory()
            },
        )
        owner.lifecycle.addObserver(
            LifecycleEventObserver { _, event ->
                val stage = when (event) {
                    Lifecycle.Event.ON_CREATE -> MiniMapLifecycleBridge.Stage.CREATED
                    Lifecycle.Event.ON_START -> MiniMapLifecycleBridge.Stage.STARTED
                    Lifecycle.Event.ON_RESUME -> MiniMapLifecycleBridge.Stage.RESUMED
                    Lifecycle.Event.ON_PAUSE -> MiniMapLifecycleBridge.Stage.STARTED
                    Lifecycle.Event.ON_STOP -> MiniMapLifecycleBridge.Stage.CREATED
                    Lifecycle.Event.ON_DESTROY -> MiniMapLifecycleBridge.Stage.DESTROYED
                    else -> return@LifecycleEventObserver
                }
                bridge.moveToStage(stage)
            },
        )
        mapView.addOnDidFinishLoadingStyleListener {
            coverOverlay.animate().alpha(0f).setDuration(220L).withEndAction {
                coverOverlay.visibility = View.GONE
            }.start()
        }
        mapView.getMapAsync { map ->
            map.uiSettings.isCompassEnabled = false
            val snapshot = trackingStateHolder.snapshot.value
            val target = snapshot.nearestStation?.station?.let { LatLng(it.lat, it.lng) }
                ?: LatLng(35.6812, 139.7671)
            map.moveCamera(
                CameraUpdateFactory.newCameraPosition(
                    CameraPosition.Builder().target(target).zoom(13.0).build(),
                ),
            )
            map.setStyle(Style.Builder().fromUri(settings.lightStyleUrl))
        }

        val params = WindowManager.LayoutParams(
            720,
            520,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
            PixelFormat.TRANSLUCENT,
        ).apply {
            gravity = Gravity.CENTER
        }
        try {
            wm.addView(container, params)
            miniMapContainer = container
            miniMapView = mapView
            miniMapBridge = bridge
            miniMapOwner = owner
            owner.moveTo(Lifecycle.State.RESUMED)
        } catch (_: Exception) {
            owner.moveTo(Lifecycle.State.DESTROYED)
        }
    }

    private fun attachDragHandler(
        view: View,
        params: WindowManager.LayoutParams,
        wm: WindowManager,
    ) {
        var initialX = 0
        var initialY = 0
        var touchStartX = 0f
        var touchStartY = 0f
        var moved = false

        view.setOnTouchListener { v, event ->
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    initialX = params.x
                    initialY = params.y
                    touchStartX = event.rawX
                    touchStartY = event.rawY
                    moved = false
                    false
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = (event.rawX - touchStartX).toInt()
                    val dy = (event.rawY - touchStartY).toInt()
                    if (abs(dx) > 12 || abs(dy) > 12) moved = true
                    params.x = initialX + dx
                    params.y = initialY + dy
                    runCatching { wm.updateViewLayout(v, params) }
                    moved
                }
                MotionEvent.ACTION_UP -> {
                    if (moved) {
                        val safe = computeSafeRect(wm)
                        val snapped = OverlayGeometry.snapAndComputeRatio(safe, v.width.coerceAtLeast(1), v.height.coerceAtLeast(1), params.x, params.y)
                        params.x = snapped.x
                        params.y = snapped.y
                        runCatching { wm.updateViewLayout(v, params) }
                        mainScope.launch {
                            val current = deviceLocalStateDataSource.state.first()
                            deviceLocalStateDataSource.updateHudPosition(
                                anchorEdge = snapped.anchorEdge,
                                posXRatio = snapped.posXRatio,
                                posYRatio = snapped.posYRatio,
                                collapsed = current.miniHudCollapsed,
                            )
                        }
                    }
                    moved
                }
                else -> false
            }
        }
    }

    private suspend fun applyClampedHudLayout(wm: WindowManager) {
        val view = hudView ?: return
        val params = hudParams ?: return
        val state = deviceLocalStateDataSource.get()
        val safe = computeSafeRect(wm)
        val layout = OverlayGeometry.computeClampedHudPosition(safe, view.width.coerceAtLeast(1), view.height.coerceAtLeast(1), state)
        params.x = layout.x
        params.y = layout.y
        runCatching { wm.updateViewLayout(view, params) }
    }

    private fun removeBanner(wm: WindowManager) {
        bannerDismissJob?.cancel()
        bannerDismissJob = null
        bannerView?.let { runCatching { wm.removeView(it) } }
        bannerView = null
        bannerOwner?.moveTo(Lifecycle.State.DESTROYED)
        bannerOwner = null
    }

    private fun removeMiniHud(wm: WindowManager) {
        // The expanded mini-map/radar belongs to the HUD; disabling or
        // detaching the HUD must not leave it orphaned on screen.
        removeMiniMapOverlay(wm)
        hudExpanded.value = false
        hudView?.let { runCatching { wm.removeView(it) } }
        hudView = null
        hudParams = null
        hudOwner?.moveTo(Lifecycle.State.DESTROYED)
        hudOwner = null
    }

    private fun removeMiniMapOverlay(wm: WindowManager) {
        miniMapOwner?.moveTo(Lifecycle.State.DESTROYED)
        miniMapContainer?.let { runCatching { wm.removeView(it) } }
        miniMapContainer = null
        miniMapView = null
        miniMapBridge = null
        miniMapOwner = null
    }

    private fun computeSafeRect(wm: WindowManager): SafeRect {
        val metrics = wm.currentWindowMetrics
        val bounds = metrics.bounds
        val insets = metrics.windowInsets.getInsetsIgnoringVisibility(
            WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout(),
        )
        return SafeRect(
            left = bounds.left + insets.left,
            top = bounds.top + insets.top,
            right = bounds.right - insets.right,
            bottom = bounds.bottom - insets.bottom,
        )
    }
}

@Composable
private fun BannerCard(
    payload: BannerPayload,
    backgroundColorHex: String? = null,
    backgroundAlphaPercent: Int = 100,
    onDismiss: () -> Unit,
) {
    // Custom background: text color is auto-picked black/white for
    // contrast. Null/invalid hex keeps the theme default surface.
    val backgroundArgb = backgroundColorHex?.let { hex ->
        runCatching { AndroidColor.parseColor(hex).toLong() and 0xFFFFFFFFL }.getOrNull()
    }
    // Only the background gets the configured opacity; text and badges
    // stay fully opaque for readability.
    val backgroundAlpha = BannerLayoutPolicy.backgroundAlpha(backgroundAlphaPercent)
    val backgroundColor = backgroundArgb?.let { Color(it.toInt()).copy(alpha = backgroundAlpha) }
    val contentColor = backgroundArgb?.let {
        Color(BannerColorPolicy.textColorArgbForBackground(it).toInt())
    }
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp)
            .clickable(onClick = onDismiss),
        shape = RoundedCornerShape(16.dp),
        // Tonal elevation would paint an opaque tint over a translucent
        // background, defeating the alpha setting.
        tonalElevation = if (backgroundAlpha < 1f) 0.dp else 6.dp,
        shadowElevation = 6.dp,
        color = backgroundColor
            ?: MaterialTheme.colorScheme.surface.copy(alpha = backgroundAlpha),
        contentColor = contentColor ?: MaterialTheme.colorScheme.onSurface,
    ) {
        Row(
            modifier = Modifier.padding(14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Column(modifier = Modifier.weight(1f)) {
                val lineSuffix = if (payload.extraLineCount > 0) " ほか${payload.extraLineCount}路線" else ""
                Text(
                    text = "${payload.primaryLineName}$lineSuffix",
                    style = MaterialTheme.typography.labelMedium,
                )
                Text(
                    text = payload.stationName,
                    style = MaterialTheme.typography.titleMedium,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = "現在地から ${TrackingNotifications.formatDistance(payload.distanceMeters)}",
                    style = MaterialTheme.typography.bodySmall,
                )
            }
            Column(
                horizontalAlignment = Alignment.End,
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                if (payload.isTargetAlert) {
                    Badge(
                        containerColor = contentColor ?: MaterialTheme.colorScheme.error,
                        contentColor = backgroundColor?.copy(alpha = 1f)
                            ?: MaterialTheme.colorScheme.onError,
                    ) {
                        Text("指定駅", modifier = Modifier.padding(horizontal = 4.dp))
                    }
                }
                Badge(
                    containerColor = contentColor ?: MaterialTheme.colorScheme.error,
                    contentColor = backgroundColor?.copy(alpha = 1f)
                        ?: MaterialTheme.colorScheme.onError,
                ) {
                    val label = payload.newStationState
                        ?.let(NewStationClassifier::badgeLabel)
                        ?: if (payload.isAccessed) "済" else "未アクセス"
                    Text(label, modifier = Modifier.padding(horizontal = 4.dp))
                }
            }
        }
    }
}

@Composable
private fun MiniHudCard(
    nearest: NearbyStation?,
    lastFix: io.github.myurar1a.moyorie.core.location.LocationFix?,
    isNearestAccessed: Boolean,
    collapsed: Boolean,
    expanded: Boolean,
    alpha: Float,
    onToggleCollapse: () -> Unit,
    onTapBody: () -> Unit,
) {
    Surface(
        modifier = Modifier
            .alpha(alpha.coerceIn(0.3f, 1.0f))
            .clickable(onClick = onTapBody),
        shape = RoundedCornerShape(14.dp),
        tonalElevation = 6.dp,
        shadowElevation = 6.dp,
    ) {
        Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    text = nearest?.station?.name ?: "測位待機",
                    style = MaterialTheme.typography.labelLarge,
                )
                Text(
                    text = if (collapsed) "▸" else "▾",
                    modifier = Modifier.clickable(onClick = onToggleCollapse),
                )
            }
            if (!collapsed && nearest != null) {
                Text(
                    text = TrackingNotifications.formatDistance(nearest.displayDistanceMeters),
                    style = MaterialTheme.typography.bodySmall,
                )
                if (expanded) {
                    MiniRadarCanvas(
                        center = lastFix?.let { GeoPoint(it.lat, it.lng) },
                        pins = listOf(
                            nearest.station.toMapPin(
                                if (isNearestAccessed) StationPinKind.ACCESSED else StationPinKind.UNACCESSED,
                                isNearest = true,
                            ),
                        ),
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(MaterialTheme.colorScheme.surfaceVariant),
                    )
                }
            }
        }
    }
}
