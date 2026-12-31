package io.github.myurar1a.moyorie.impl.map.play

import android.content.Context
import android.content.pm.PackageManager
import android.graphics.Color
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.google.android.gms.maps.CameraUpdateFactory
import com.google.android.gms.maps.GoogleMap
import com.google.android.gms.maps.GoogleMapOptions
import com.google.android.gms.maps.MapView
import com.google.android.gms.maps.model.CircleOptions
import com.google.android.gms.maps.model.Dash
import com.google.android.gms.maps.model.Gap
import com.google.android.gms.maps.model.LatLng
import com.google.android.gms.maps.model.MapColorScheme
import com.google.android.gms.maps.model.PolygonOptions
import com.google.android.gms.maps.model.PolylineOptions
import dagger.Binds
import dagger.Module
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import dagger.multibindings.IntoSet
import io.github.myurar1a.moyorie.core.engine.PolylineCodec
import com.google.android.gms.maps.model.Circle
import com.google.android.gms.maps.model.Polygon
import com.google.android.gms.maps.model.Polyline
import io.github.myurar1a.moyorie.core.map.MapCallbacks
import io.github.myurar1a.moyorie.core.map.MapCameraLogic
import io.github.myurar1a.moyorie.core.map.MapCameraState
import io.github.myurar1a.moyorie.core.map.MapGeoJsonBuilder
import io.github.myurar1a.moyorie.core.map.MapOverlayPayload
import io.github.myurar1a.moyorie.core.map.MapPayloadDiff
import io.github.myurar1a.moyorie.core.map.VoronoiBoundaryRole
import io.github.myurar1a.moyorie.core.map.VoronoiCellStyleResolver
import io.github.myurar1a.moyorie.core.map.MapRenderer
import io.github.myurar1a.moyorie.core.map.MiniMapLifecycleBridge
import io.github.myurar1a.moyorie.core.map.MiniMapViewAdapter
import io.github.myurar1a.moyorie.core.map.StationPinKind
import io.github.myurar1a.moyorie.core.map.VoronoiDiagramKind
import io.github.myurar1a.moyorie.core.model.BoundingBox
import io.github.myurar1a.moyorie.core.model.LineKind
import io.github.myurar1a.moyorie.core.model.MapEngine
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Google Maps SDK renderer (`play` flavors only).
 * Syncs `MapColorScheme.DARK / LIGHT` explicitly with `isDarkTheme` and shows a safe fallback
 * when `MAPS_API_KEY` is absent.
 */
@Singleton
class GoogleMapRenderer @Inject constructor() : MapRenderer {
    override val engine: MapEngine = MapEngine.GOOGLE_MAPS

    @Composable
    override fun Render(
        payload: MapOverlayPayload,
        callbacks: MapCallbacks,
        modifier: Modifier,
    ) {
        val context = LocalContext.current
        val hasApiKey = remember(context) { hasMapsApiKey(context) }
        if (!hasApiKey) {
            Column(
                modifier = modifier
                    .fillMaxSize()
                    .padding(24.dp),
                verticalArrangement = Arrangement.Center,
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Text(
                    text = "Google Maps APIキーが未設定です",
                    style = MaterialTheme.typography.titleMedium,
                )
                Text(
                    text = "設定画面で地図エンジンを MapLibre に切り替えてください。",
                    style = MaterialTheme.typography.bodySmall,
                )
            }
            return
        }
        // Separate composable so the early return above can never change the
        // composition slot layout of the map content.
        GoogleMapContent(payload, callbacks, modifier)
    }

    @Composable
    private fun GoogleMapContent(
        payload: MapOverlayPayload,
        callbacks: MapCallbacks,
        modifier: Modifier,
    ) {
        val context = LocalContext.current
        val lifecycleOwner = LocalLifecycleOwner.current
        val latestCallbacks by rememberUpdatedState(callbacks)
        val latestPayload by rememberUpdatedState(payload)

        val mapView = remember {
            MapView(
                context,
                GoogleMapOptions().mapColorScheme(
                    if (payload.isDarkTheme) MapColorScheme.DARK else MapColorScheme.LIGHT,
                ),
            )
        }
        var googleMap by remember { mutableStateOf<GoogleMap?>(null) }
        var lastAppliedPayload by remember { mutableStateOf<MapOverlayPayload?>(null) }
        var lastAppliedCommandSequence by remember { mutableStateOf<Long?>(null) }
        var appliedColorSchemeDark by remember { mutableStateOf<Boolean?>(null) }
        var appliedTopPaddingPx by remember { mutableStateOf(-1) }
        // Overlay objects kept per layer group so an update only removes and
        // re-adds the groups whose inputs changed, instead of clear() +
        // re-adding every polyline/polygon/circle on every recomposition.
        val lineObjects = remember { mutableListOf<Polyline>() }
        val voronoiObjects = remember { mutableListOf<Polygon>() }
        val trackObjects = remember { mutableListOf<Polyline>() }
        val radarObjects = remember { mutableListOf<Circle>() }
        val pinObjects = remember { mutableListOf<Circle>() }
        val userObjects = remember { mutableListOf<Circle>() }

        val lifecycleBridge = remember(mapView) {
            MiniMapLifecycleBridge(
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
        }

        DisposableEffect(lifecycleOwner, mapView) {
            val observer = LifecycleEventObserver { _, event ->
                val target = when (event) {
                    Lifecycle.Event.ON_CREATE -> MiniMapLifecycleBridge.Stage.CREATED
                    Lifecycle.Event.ON_START -> MiniMapLifecycleBridge.Stage.STARTED
                    Lifecycle.Event.ON_RESUME -> MiniMapLifecycleBridge.Stage.RESUMED
                    Lifecycle.Event.ON_PAUSE -> MiniMapLifecycleBridge.Stage.STARTED
                    Lifecycle.Event.ON_STOP -> MiniMapLifecycleBridge.Stage.CREATED
                    Lifecycle.Event.ON_DESTROY -> MiniMapLifecycleBridge.Stage.DESTROYED
                    else -> return@LifecycleEventObserver
                }
                lifecycleBridge.moveToStage(target)
            }
            lifecycleOwner.lifecycle.addObserver(observer)
            onDispose {
                lifecycleOwner.lifecycle.removeObserver(observer)
                lifecycleBridge.moveToStage(MiniMapLifecycleBridge.Stage.DESTROYED)
            }
        }

        fun visibleBounds(gMap: GoogleMap): BoundingBox? = runCatching {
            val b = gMap.projection.visibleRegion.latLngBounds
            BoundingBox(
                minLat = b.southwest.latitude,
                maxLat = b.northeast.latitude,
                minLng = b.southwest.longitude,
                maxLng = b.northeast.longitude,
            ).takeIf { MapCameraLogic.isUsableBounds(it) }
        }.getOrNull()

        fun reportCameraIdle(gMap: GoogleMap) {
            val pos = gMap.cameraPosition
            latestCallbacks.onCameraMoved(
                MapCameraState(
                    lat = pos.target.latitude,
                    lng = pos.target.longitude,
                    zoom = pos.zoom.toDouble(),
                    bearing = pos.bearing.toDouble(),
                    // Echo the current follow mode; only a user gesture ends it.
                    followUser = latestPayload.camera.followUser,
                ),
                visibleBounds(gMap),
            )
        }

        AndroidView(
            modifier = modifier.fillMaxSize(),
            factory = {
                mapView.apply {
                    addOnLayoutChangeListener { _, left, top, right, bottom, oldLeft, oldTop, oldRight, oldBottom ->
                        if (right - left != oldRight - oldLeft || bottom - top != oldBottom - oldTop) {
                            googleMap?.let { gMap -> post { reportCameraIdle(gMap) } }
                        }
                    }
                    getMapAsync { gMap ->
                        googleMap = gMap
                        // The app draws its own compass button; the SDK's
                        // built-in compass would duplicate it.
                        gMap.uiSettings.isCompassEnabled = false
                        appliedTopPaddingPx = latestPayload.viewportTopPaddingPx
                        gMap.setPadding(0, appliedTopPaddingPx, 0, 0)
                        // Initial position already reflects the latest camera
                        // state, so any pending command counts as applied.
                        lastAppliedCommandSequence = latestPayload.cameraCommand?.sequence
                        gMap.mapColorScheme = if (latestPayload.isDarkTheme) MapColorScheme.DARK else MapColorScheme.LIGHT
                        appliedColorSchemeDark = latestPayload.isDarkTheme
                        gMap.moveCamera(
                            CameraUpdateFactory.newCameraPosition(
                                com.google.android.gms.maps.model.CameraPosition.Builder()
                                    .target(LatLng(latestPayload.camera.lat, latestPayload.camera.lng))
                                    .zoom(latestPayload.camera.zoom.toFloat())
                                    .bearing(latestPayload.camera.bearing.toFloat())
                                    .build(),
                            ),
                        )
                        gMap.setOnCameraMoveStartedListener { reason ->
                            if (reason == GoogleMap.OnCameraMoveStartedListener.REASON_GESTURE) {
                                latestCallbacks.onUserCameraGesture()
                            }
                        }
                        gMap.setOnCameraIdleListener { reportCameraIdle(gMap) }
                        var lastReportedBearing = gMap.cameraPosition.bearing.toDouble()
                        gMap.setOnCameraMoveListener {
                            val bearing = gMap.cameraPosition.bearing.toDouble()
                            if (MapCameraLogic.bearingDifference(bearing, lastReportedBearing) >
                                MapCameraLogic.BEARING_EPSILON_DEG
                            ) {
                                lastReportedBearing = bearing
                                latestCallbacks.onBearingChanged(bearing)
                            }
                        }
                        gMap.setOnMapClickListener { latLng ->
                            val cluster = MapGeoJsonBuilder.resolveTappedCluster(
                                tapLat = latLng.latitude,
                                tapLng = latLng.longitude,
                                voronoiCells = latestPayload.judgmentVoronoiCells,
                                pins = latestPayload.pins,
                            )
                            if (cluster != null) {
                                latestCallbacks.onClusterTapped(cluster)
                            }
                        }
                    }
                }
            },
            update = {
                val gMap = googleMap ?: return@AndroidView
                if (appliedTopPaddingPx != payload.viewportTopPaddingPx) {
                    appliedTopPaddingPx = payload.viewportTopPaddingPx
                    gMap.setPadding(0, appliedTopPaddingPx, 0, 0)
                    // Re-centre immediately on fullscreen enter/exit.
                    gMap.moveCamera(
                        CameraUpdateFactory.newCameraPosition(gMap.cameraPosition),
                    )
                }
                if (appliedColorSchemeDark != payload.isDarkTheme) {
                    appliedColorSchemeDark = payload.isDarkTheme
                    gMap.mapColorScheme = if (payload.isDarkTheme) MapColorScheme.DARK else MapColorScheme.LIGHT
                }
                val previous = lastAppliedPayload
                if (payload != previous) {
                    applyOverlayGroups(
                        gMap = gMap,
                        payload = payload,
                        previous = previous,
                        lineObjects = lineObjects,
                        voronoiObjects = voronoiObjects,
                        trackObjects = trackObjects,
                        radarObjects = radarObjects,
                        pinObjects = pinObjects,
                        userObjects = userObjects,
                    )
                    lastAppliedPayload = payload
                }

                val command = payload.cameraCommand
                if (MapCameraLogic.shouldApplyCommand(lastAppliedCommandSequence, command) && command != null) {
                    lastAppliedCommandSequence = command.sequence
                    val update = CameraUpdateFactory.newCameraPosition(
                        com.google.android.gms.maps.model.CameraPosition.Builder()
                            .target(LatLng(command.lat, command.lng))
                            .zoom(command.zoom.toFloat())
                            .bearing(command.bearing.toFloat())
                            .build(),
                    )
                    if (command.animate) gMap.animateCamera(update) else gMap.moveCamera(update)
                } else if (payload.camera.followUser) {
                    val pos = gMap.cameraPosition
                    if (MapCameraLogic.cameraDiffers(
                            pos.target.latitude, pos.target.longitude,
                            pos.zoom.toDouble(), pos.bearing.toDouble(), payload.camera,
                        )
                    ) {
                        gMap.animateCamera(
                            CameraUpdateFactory.newCameraPosition(
                                com.google.android.gms.maps.model.CameraPosition.Builder()
                                    .target(LatLng(payload.camera.lat, payload.camera.lng))
                                    .zoom(payload.camera.zoom.toFloat())
                                    .bearing(payload.camera.bearing.toFloat())
                                    .build(),
                            ),
                        )
                    }
                }
            },
        )
    }

    private fun applyOverlayGroups(
        gMap: GoogleMap,
        payload: MapOverlayPayload,
        previous: MapOverlayPayload?,
        lineObjects: MutableList<Polyline>,
        voronoiObjects: MutableList<Polygon>,
        trackObjects: MutableList<Polyline>,
        radarObjects: MutableList<Circle>,
        pinObjects: MutableList<Circle>,
        userObjects: MutableList<Circle>,
    ) {
        // 2. Railway polylines. JR and Shinkansen share the same map symbol
        // (black outline, band, coloured dashes) with band/dash colours
        // switching by (kind x light/dark); other lines keep their colour,
        // extra (closed) lines stay grey dashed. The symbol's total width
        // is only ~1.36x an ordinary line, and all three railway layers
        // are opaque.
        val diff = MapPayloadDiff.diff(previous, payload)
        if (diff.lines) {
            lineObjects.forEach { it.remove() }
            lineObjects.clear()
            if (payload.showLinePolylines) {
                val dashPattern = listOf(Dash(14f), Gap(10f))
                // Dash 6x / gap 3x the band width, in px.
                val railDashPattern = listOf(
                    Dash(MapGeoJsonBuilder.GOOGLE_RAIL_BAND_WIDTH_PX * MapGeoJsonBuilder.RAIL_DASH_WIDTH_MULTIPLE),
                    Gap(MapGeoJsonBuilder.GOOGLE_RAIL_BAND_WIDTH_PX * MapGeoJsonBuilder.RAIL_GAP_WIDTH_MULTIPLE),
                )
                for (seg in payload.lineSegments) {
                    val pts = PolylineCodec.decode(seg.encodedCoords)
                        .filter { it.lat.isFinite() && it.lng.isFinite() && it.lat in -90.0..90.0 && it.lng in -180.0..180.0 }
                    if (pts.size < 2) continue
                    val latLngs = pts.map { LatLng(it.lat, it.lng) }
                    // resolveLineColor only returns validated #RRGGBB or a
                    // fallback, so parseColor cannot throw here.
                    val color = Color.parseColor(MapGeoJsonBuilder.resolveLineColor(seg, payload.isDarkTheme))
                    when {
                        seg.isExtra -> lineObjects.add(
                            gMap.addPolyline(
                                PolylineOptions().addAll(latLngs).color(color).width(5f).pattern(dashPattern),
                            ),
                        )
                        seg.lineKind == LineKind.JR || seg.lineKind == LineKind.SHINKANSEN -> {
                            val rail = MapGeoJsonBuilder.resolveRailColors(
                                seg.lineKind, payload.isDarkTheme,
                            )!!
                            lineObjects.add(
                                gMap.addPolyline(
                                    PolylineOptions().addAll(latLngs)
                                        .color(Color.parseColor(rail.outlineHex))
                                        .width(MapGeoJsonBuilder.GOOGLE_RAIL_OUTLINE_WIDTH_PX),
                                ),
                            )
                            lineObjects.add(
                                gMap.addPolyline(
                                    PolylineOptions().addAll(latLngs)
                                        .color(Color.parseColor(rail.bandHex))
                                        .width(MapGeoJsonBuilder.GOOGLE_RAIL_BAND_WIDTH_PX),
                                ),
                            )
                            lineObjects.add(
                                gMap.addPolyline(
                                    PolylineOptions().addAll(latLngs)
                                        .color(Color.parseColor(rail.dashHex))
                                        .width(MapGeoJsonBuilder.GOOGLE_RAIL_BAND_WIDTH_PX)
                                        .pattern(railDashPattern),
                                ),
                            )
                        }
                        else -> lineObjects.add(
                            gMap.addPolyline(
                                PolylineOptions().addAll(latLngs).color(color)
                                    .width(MapGeoJsonBuilder.GOOGLE_OTHER_LINE_WIDTH_PX),
                            ),
                        )
                    }
                }
            }
        }

        // 3. Dual Voronoi cells. The non-judgment diagram is added first
        // (plain boundaries in its configured colour); the judgment
        // diagram goes on top and alone carries the accessed fill and
        // nearest/selected emphasis (boundary-emphasis scheme, resolved
        // by the shared VoronoiCellStyleResolver so both engines agree).
        // The judgment diagram also renders fill-only when the accessed
        // fill is on even if its boundary toggle is off.
        if (diff.voronoi) {
            voronoiObjects.forEach { it.remove() }
            voronoiObjects.clear()
            val kinds = listOf(
                VoronoiDiagramKind.GAME_SPEC,
                VoronoiDiagramKind.REAL_DISTANCE,
            ).sortedBy { it == payload.voronoiJudgmentKind }
            for (kind in kinds) {
                val isJudgment = kind == payload.voronoiJudgmentKind
                val showBoundary = payload.showVoronoi && when (kind) {
                    VoronoiDiagramKind.GAME_SPEC -> payload.voronoiShowGameSpec
                    VoronoiDiagramKind.REAL_DISTANCE -> payload.voronoiShowRealDistance
                }
                if (!showBoundary && !(isJudgment && payload.voronoiAccessedFillEnabled)) {
                    continue
                }
                val cells = when (kind) {
                    VoronoiDiagramKind.GAME_SPEC -> payload.effectiveGameVoronoiCells
                    VoronoiDiagramKind.REAL_DISTANCE -> payload.effectiveRealVoronoiCells
                }
                val boundaryHex = when (kind) {
                    VoronoiDiagramKind.GAME_SPEC -> payload.voronoiGameColorHex
                    VoronoiDiagramKind.REAL_DISTANCE -> payload.voronoiRealColorHex
                }
                val boundaryRgb = if (Regex("^#[0-9A-Fa-f]{6}$").matches(boundaryHex)) {
                    Color.parseColor(boundaryHex)
                } else {
                    Color.parseColor("#607D8B")
                }
                val normalStroke = Color.argb(
                    153, Color.red(boundaryRgb), Color.green(boundaryRgb), Color.blue(boundaryRgb),
                )
                for (cell in cells) {
                    if (cell.polygon.size < 3 || cell.polygon.any { !it.lat.isFinite() || !it.lng.isFinite() }) continue
                    val style = VoronoiCellStyleResolver.resolve(
                        cell = cell,
                        nearestStationId = if (isJudgment) payload.nearestStationId else null,
                        selectedStationId = if (isJudgment) payload.selectedStationId else null,
                        accessedStationIds = if (isJudgment) payload.accessedStationIds else emptySet(),
                        accessedFillEnabled = isJudgment && payload.voronoiAccessedFillEnabled,
                        accessedFillColorHex = payload.voronoiAccessedFillColorHex,
                        accessedFillOpacity = payload.voronoiAccessedFillOpacity,
                    )
                    val fill = style.fillColorHex?.let { hex ->
                        val rgb = Color.parseColor(hex)
                        Color.argb(
                            (style.fillOpacity.coerceIn(0f, 1f) * 255).toInt(),
                            Color.red(rgb), Color.green(rgb), Color.blue(rgb),
                        )
                    } ?: Color.TRANSPARENT
                    val (strokeColor, strokeWidth) = when (style.boundaryRole) {
                        VoronoiBoundaryRole.SELECTED -> Color.parseColor("#00ACC1") to 6f
                        VoronoiBoundaryRole.NEAREST -> Color.parseColor("#FF6F00") to 6f
                        VoronoiBoundaryRole.NONE ->
                            if (showBoundary) {
                                normalStroke to 2.5f
                            } else {
                                Color.TRANSPARENT to 0f
                            }
                    }
                    voronoiObjects.add(
                        gMap.addPolygon(
                            PolygonOptions()
                                .addAll(cell.polygon.map { LatLng(it.lat, it.lng) })
                                .strokeColor(strokeColor)
                                .strokeWidth(strokeWidth)
                                .fillColor(fill),
                        ),
                    )
                }
            }
        }

        // 4. Track log
        if (diff.track) {
            trackObjects.forEach { it.remove() }
            trackObjects.clear()
            val validTrack = payload.trackPoints.filter {
                it.lat.isFinite() && it.lng.isFinite() && it.lat in -90.0..90.0 && it.lng in -180.0..180.0
            }
            if (validTrack.size >= 2) {
                trackObjects.add(
                    gMap.addPolyline(
                        PolylineOptions()
                            .addAll(validTrack.map { LatLng(it.lat, it.lng) })
                            .color(Color.parseColor("#00ACC1"))
                            .width(8f),
                    ),
                )
            }
        }

        // 5. Distance circles (interval * count)
        if (diff.radar) {
            radarObjects.forEach { it.remove() }
            radarObjects.clear()
            if (payload.showDistanceCircles) {
                payload.userLocation?.let { user ->
                    if (user.point.lat.isFinite() && user.point.lng.isFinite()) {
                        MapGeoJsonBuilder.buildDistanceCircleRadii(
                            payload.distanceCircleIntervalMeters,
                            payload.distanceCircleCount,
                        ).forEach { r ->
                            radarObjects.add(
                                gMap.addCircle(
                                    CircleOptions()
                                        .center(LatLng(user.point.lat, user.point.lng))
                                        .radius(r)
                                        .strokeColor(Color.argb(150, 30, 136, 229))
                                        .strokeWidth(2.5f)
                                        .fillColor(Color.TRANSPARENT),
                                ),
                            )
                        }
                    }
                }
            }
        }

        // 6. Station pins, styled by the shared StationPinStyleResolver
        // (opaque attribute fill / accessed centre dot / designated ring).
        if (diff.pins) {
            pinObjects.forEach { it.remove() }
            pinObjects.clear()
            for (pin in payload.pins) {
                if (!pin.lat.isFinite() || !pin.lng.isFinite() || pin.lat !in -90.0..90.0 || pin.lng !in -180.0..180.0) continue
                val style = MapGeoJsonBuilder.pinStyle(
                    pin, payload.pinColorMode, payload.stationPinAttrAccessOutlineEnabled,
                )
                val baseRadiusMeters = when {
                    pin.isSelected -> 60.0
                    pin.isNearest -> 55.0
                    pin.kind == StationPinKind.TARGET -> 45.0
                    pin.isDeleted -> 26.0
                    else -> 32.0
                }
                val radiusMeters = baseRadiusMeters * style.radiusScale
                val center = LatLng(pin.lat, pin.lng)
                style.ringArgb?.let { ringArgb ->
                    pinObjects.add(
                        gMap.addCircle(
                            CircleOptions()
                                .center(center)
                                .radius(radiusMeters * 1.55)
                                .fillColor(Color.TRANSPARENT)
                                .strokeColor(ringArgb.toInt())
                                .strokeWidth(4f),
                        ),
                    )
                }
                val fillArgb = style.fillArgb.toInt()
                val fill = Color.argb(
                    (style.alpha.coerceIn(0f, 1f) * Color.alpha(fillArgb)).toInt(),
                    Color.red(fillArgb), Color.green(fillArgb), Color.blue(fillArgb),
                )
                pinObjects.add(
                    gMap.addCircle(
                        CircleOptions()
                            .center(center)
                            .radius(radiusMeters)
                            .fillColor(fill)
                            .strokeColor(style.strokeArgb.toInt())
                            .strokeWidth(style.strokeWidthPx.coerceAtLeast(1f) * 1.6f),
                    ),
                )
                // Accessed-station centre dot (attribute mode), added after
                // the pin so it draws on top; well inside the designated
                // ring, so the two marks never collide.
                style.centerDotArgb?.let { centerDotArgb ->
                    pinObjects.add(
                        gMap.addCircle(
                            CircleOptions()
                                .center(center)
                                .radius(radiusMeters * style.centerDotRadiusScale)
                                .fillColor(centerDotArgb.toInt())
                                .strokeColor(Color.WHITE)
                                .strokeWidth(2f),
                        ),
                    )
                }
            }
        }

        // 7. User location blue dot + accuracy circle
        if (diff.userLocation) {
            userObjects.forEach { it.remove() }
            userObjects.clear()
            payload.userLocation?.let { user ->
                if (!user.point.lat.isFinite() || !user.point.lng.isFinite()) return@let
                val latLng = LatLng(user.point.lat, user.point.lng)
                if (user.accuracyMeters > 0f && user.accuracyMeters.isFinite()) {
                    userObjects.add(
                        gMap.addCircle(
                            CircleOptions()
                                .center(latLng)
                                .radius(user.accuracyMeters.toDouble())
                                .strokeColor(Color.argb(110, 66, 133, 244))
                                .strokeWidth(1.5f)
                                .fillColor(Color.argb(46, 66, 133, 244)),
                        ),
                    )
                }
                userObjects.add(
                    gMap.addCircle(
                        CircleOptions()
                            .center(latLng)
                            .radius(18.0)
                            .fillColor(Color.parseColor("#1A73E8"))
                            .strokeColor(Color.WHITE)
                            .strokeWidth(4f),
                    ),
                )
            }
        }
    }

    private fun hasMapsApiKey(context: Context): Boolean = runCatching {
        val ai = context.packageManager.getApplicationInfo(context.packageName, PackageManager.GET_META_DATA)
        !ai.metaData?.getString("com.google.android.geo.API_KEY").isNullOrBlank()
    }.getOrDefault(false)
}

@Module
@InstallIn(SingletonComponent::class)
abstract class PlayMapModule {
    @Binds
    @IntoSet
    abstract fun bindGoogleMapRenderer(impl: GoogleMapRenderer): MapRenderer
}
