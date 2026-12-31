package io.github.myurar1a.moyorie.core.map

import android.graphics.Color
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import dagger.Binds
import dagger.Module
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import dagger.multibindings.IntoSet
import io.github.myurar1a.moyorie.core.model.BoundingBox
import io.github.myurar1a.moyorie.core.model.MapEngine
import org.maplibre.android.camera.CameraPosition
import org.maplibre.android.camera.CameraUpdateFactory
import org.maplibre.android.geometry.LatLng
import org.maplibre.android.maps.MapLibreMap
import org.maplibre.android.maps.MapView
import org.maplibre.android.maps.Style
import org.maplibre.android.style.expressions.Expression
import org.maplibre.android.style.layers.CircleLayer
import org.maplibre.android.style.layers.FillLayer
import org.maplibre.android.style.layers.LineLayer
import org.maplibre.android.style.layers.PropertyFactory.circleColor
import org.maplibre.android.style.layers.PropertyFactory.circleOpacity
import org.maplibre.android.style.layers.PropertyFactory.circleRadius
import org.maplibre.android.style.layers.PropertyFactory.circleStrokeColor
import org.maplibre.android.style.layers.PropertyFactory.circleStrokeOpacity
import org.maplibre.android.style.layers.PropertyFactory.circleStrokeWidth
import org.maplibre.android.style.layers.PropertyFactory.fillColor
import org.maplibre.android.style.layers.PropertyFactory.fillOpacity
import org.maplibre.android.style.layers.PropertyFactory.lineColor
import org.maplibre.android.style.layers.PropertyFactory.lineDasharray
import org.maplibre.android.style.layers.PropertyFactory.lineOpacity
import org.maplibre.android.style.layers.PropertyFactory.lineWidth
import org.maplibre.android.style.sources.GeoJsonSource
import javax.inject.Inject
import javax.inject.Singleton

interface MapRenderer {
    val engine: MapEngine

    @Composable
    fun Render(
        payload: MapOverlayPayload,
        callbacks: MapCallbacks,
        modifier: Modifier,
    )
}

@Singleton
class MapLibreMapRenderer @Inject constructor() : MapRenderer {
    override val engine: MapEngine = MapEngine.MAPLIBRE

    @Composable
    override fun Render(
        payload: MapOverlayPayload,
        callbacks: MapCallbacks,
        modifier: Modifier,
    ) {
        val context = LocalContext.current
        val lifecycleOwner = LocalLifecycleOwner.current
        val latestCallbacks by rememberUpdatedState(callbacks)
        val latestPayload by rememberUpdatedState(payload)

        MapLibreInitializer.ensureInitialized(context)

        val mapView = remember { MapView(context) }
        var mapInstance by remember { mutableStateOf<MapLibreMap?>(null) }
        // Style state machine: requestedUrl is what the payload asks for,
        // loadingUrl is the in-flight setStyle call, activeStyle is usable.
        // A failure must not leave requestedUrl marked as loaded (the old
        // code did exactly that, so a bad custom URL blanked the map until
        // the URL changed again).
        var requestedStyleUrl by remember { mutableStateOf<String?>(null) }
        var requestedRetrySequence by remember { mutableStateOf<Long?>(null) }
        var loadingStyleUrl by remember { mutableStateOf<String?>(null) }
        var activeStyle by remember { mutableStateOf<Style?>(null) }
        var lastAppliedPayload by remember { mutableStateOf<MapOverlayPayload?>(null) }
        var lastAppliedCommandSequence by remember { mutableStateOf<Long?>(null) }
        var styleGeneration by remember { mutableStateOf(0) }
        var appliedTopPaddingPx by remember { mutableStateOf(-1) }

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

        fun visibleBounds(map: MapLibreMap): BoundingBox? = runCatching {
            val b = map.projection.visibleRegion.latLngBounds
            BoundingBox(
                minLat = b.latitudeSouth,
                maxLat = b.latitudeNorth,
                minLng = b.longitudeWest,
                maxLng = b.longitudeEast,
            ).takeIf { MapCameraLogic.isUsableBounds(it) }
        }.getOrNull()

        fun reportCameraIdle(map: MapLibreMap) {
            val pos = map.cameraPosition
            val target = pos.target ?: return
            // Echo the current follow mode; only a user gesture ends it.
            latestCallbacks.onCameraMoved(
                MapCameraState(
                    lat = target.latitude,
                    lng = target.longitude,
                    zoom = pos.zoom,
                    bearing = pos.bearing,
                    followUser = latestPayload.camera.followUser,
                ),
                visibleBounds(map),
            )
        }

        fun loadStyle(map: MapLibreMap, url: String) {
            val generation = ++styleGeneration
            loadingStyleUrl = url
            activeStyle = null
            lastAppliedPayload = null
            map.setStyle(Style.Builder().fromUri(url)) { style ->
                if (generation != styleGeneration) return@setStyle // superseded
                loadingStyleUrl = null
                installOverlayLayers(style)
                activeStyle = style
                applyOverlayData(style, latestPayload, previous = null)
                lastAppliedPayload = latestPayload
            }
        }

        AndroidView(
            modifier = modifier.fillMaxSize(),
            factory = {
                mapView.apply {
                    addOnDidFailLoadingMapListener { errorMessage ->
                        val failedUrl = loadingStyleUrl ?: return@addOnDidFailLoadingMapListener
                        loadingStyleUrl = null
                        styleGeneration++ // invalidate the failed load's callback
                        val fallback = if (latestPayload.isDarkTheme) {
                            MapOverlayPayload.DEFAULT_OPENFREEMAP_DARK
                        } else {
                            MapOverlayPayload.DEFAULT_OPENFREEMAP_LIGHT
                        }
                        latestCallbacks.onStyleLoadFailed(
                            "地図スタイルの読み込みに失敗しました: $errorMessage",
                        )
                        val map = mapInstance
                        if (map != null && failedUrl != fallback) {
                            // Recover with the bundled default style. The
                            // requested (custom) URL stays unloaded, so a
                            // later retry sequence or URL change reloads it;
                            // without one we do not loop retrying a bad URL.
                            loadStyle(map, fallback)
                        }
                    }
                    addOnLayoutChangeListener { _, left, top, right, bottom, oldLeft, oldTop, oldRight, oldBottom ->
                        if (right - left != oldRight - oldLeft || bottom - top != oldBottom - oldTop) {
                            mapInstance?.let { map -> post { reportCameraIdle(map) } }
                        }
                    }
                    getMapAsync { map ->
                        mapInstance = map
                        // The app draws its own compass button; the SDK's
                        // built-in compass would duplicate it.
                        map.uiSettings.isCompassEnabled = false
                        // Centre the camera between the top bar's bottom
                        // edge and the screen bottom (SDK padding).
                        appliedTopPaddingPx = latestPayload.viewportTopPaddingPx
                        map.setPadding(0, appliedTopPaddingPx, 0, 0)
                        // Initial position already reflects the latest camera
                        // state, so any pending command counts as applied.
                        lastAppliedCommandSequence = latestPayload.cameraCommand?.sequence
                        map.moveCamera(
                            CameraUpdateFactory.newCameraPosition(
                                CameraPosition.Builder()
                                    .target(LatLng(latestPayload.camera.lat, latestPayload.camera.lng))
                                    .zoom(latestPayload.camera.zoom)
                                    .bearing(latestPayload.camera.bearing)
                                    .build(),
                            ),
                        )
                        map.addOnCameraMoveStartedListener { reason ->
                            if (reason == MapLibreMap.OnCameraMoveStartedListener.REASON_API_GESTURE) {
                                latestCallbacks.onUserCameraGesture()
                            }
                        }
                        map.addOnCameraIdleListener { reportCameraIdle(map) }
                        var lastReportedBearing = map.cameraPosition.bearing
                        map.addOnCameraMoveListener {
                            val bearing = map.cameraPosition.bearing
                            if (MapCameraLogic.bearingDifference(bearing, lastReportedBearing) >
                                MapCameraLogic.BEARING_EPSILON_DEG
                            ) {
                                lastReportedBearing = bearing
                                latestCallbacks.onBearingChanged(bearing)
                            }
                        }
                        map.addOnMapClickListener { latLng ->
                            val cluster = MapGeoJsonBuilder.resolveTappedCluster(
                                tapLat = latLng.latitude,
                                tapLng = latLng.longitude,
                                voronoiCells = latestPayload.judgmentVoronoiCells,
                                pins = latestPayload.pins,
                            )
                            if (cluster != null) {
                                latestCallbacks.onClusterTapped(cluster)
                                true
                            } else {
                                false
                            }
                        }
                    }
                }
            },
            update = {
                val map = mapInstance ?: return@AndroidView
                if (appliedTopPaddingPx != payload.viewportTopPaddingPx) {
                    appliedTopPaddingPx = payload.viewportTopPaddingPx
                    map.setPadding(0, appliedTopPaddingPx, 0, 0)
                    // Re-centre immediately (fullscreen enter/exit must
                    // not wait for the next fix or gesture).
                    val pos = map.cameraPosition
                    pos.target?.let { target ->
                        map.moveCamera(
                            CameraUpdateFactory.newCameraPosition(
                                CameraPosition.Builder()
                                    .target(target)
                                    .zoom(pos.zoom)
                                    .bearing(pos.bearing)
                                    .build(),
                            ),
                        )
                    }
                }
                if (requestedStyleUrl != payload.styleUrl ||
                    requestedRetrySequence != payload.styleRetrySequence
                ) {
                    requestedStyleUrl = payload.styleUrl
                    requestedRetrySequence = payload.styleRetrySequence
                    loadStyle(map, payload.styleUrl)
                } else {
                    activeStyle?.let { style ->
                        if (payload != lastAppliedPayload) {
                            applyOverlayData(style, payload, previous = lastAppliedPayload)
                            lastAppliedPayload = payload
                        }
                    }
                }

                val command = payload.cameraCommand
                if (MapCameraLogic.shouldApplyCommand(lastAppliedCommandSequence, command) && command != null) {
                    lastAppliedCommandSequence = command.sequence
                    val update = CameraUpdateFactory.newCameraPosition(
                        CameraPosition.Builder()
                            .target(LatLng(command.lat, command.lng))
                            .zoom(command.zoom)
                            .bearing(command.bearing)
                            .build(),
                    )
                    if (command.animate) map.animateCamera(update) else map.moveCamera(update)
                } else if (payload.camera.followUser) {
                    val pos = map.cameraPosition
                    val target = pos.target
                    if (target != null && MapCameraLogic.cameraDiffers(
                            target.latitude, target.longitude, pos.zoom, pos.bearing, payload.camera,
                        )
                    ) {
                        map.animateCamera(
                            CameraUpdateFactory.newCameraPosition(
                                CameraPosition.Builder()
                                    .target(LatLng(payload.camera.lat, payload.camera.lng))
                                    .zoom(payload.camera.zoom)
                                    .bearing(payload.camera.bearing)
                                    .build(),
                            ),
                        )
                    }
                }
            },
        )
    }

    companion object {
        const val SRC_LINES_MAIN = "src_moyorie_lines_main"
        const val SRC_LINES_EXTRA = "src_moyorie_lines_extra"
        /** Game-spec diagram source (legacy id, kept stable). */
        const val SRC_VORONOI = "src_moyorie_voronoi"
        const val SRC_VORONOI_GAME = SRC_VORONOI
        const val SRC_VORONOI_REAL = "src_moyorie_voronoi_real"
        const val SRC_TRACK = "src_moyorie_track"
        const val SRC_RADAR = "src_moyorie_radar"
        const val SRC_PINS = "src_moyorie_pins"

        /**
         * Layer order strictly bottom-to-top per docs/04 §1.1:
         * 1. Base map -> 2. Railway lines -> 3. Voronoi -> 4. Track log -> 5. Radar -> 6. Station pins
         */
        fun installOverlayLayers(style: Style) {
            listOf(SRC_LINES_MAIN, SRC_LINES_EXTRA, SRC_VORONOI_GAME, SRC_VORONOI_REAL, SRC_TRACK, SRC_RADAR, SRC_PINS, SRC_USER_ACCURACY, SRC_USER_DOT).forEach { id ->
                if (style.getSource(id) == null) {
                    style.addSource(GeoJsonSource(id, MapGeoJsonBuilder.EMPTY_COLLECTION))
                }
            }

            // Railway lines: JR and Shinkansen share the same map symbol
            // (black outline, band, coloured dashes on top); band/dash
            // colours switch by (kind x light/dark) and travel in the
            // `bandColor` / `color` GeoJSON properties, so the layers are
            // fully data-driven. Other lines keep their colour as a solid
            // line. Dash patterns cannot be data-driven, so JR/Shinkansen
            // get their own filtered layers over the same source. The
            // symbol's total width is only ~1.33x an ordinary line, and
            // all three railway layers are opaque.
            val railKindFilter = Expression.any(
                Expression.eq(Expression.get("kind"), Expression.literal("JR")),
                Expression.eq(Expression.get("kind"), Expression.literal("SHINKANSEN")),
            )
            if (style.getLayer("lyr_moyorie_lines_rail_outline") == null) {
                style.addLayer(
                    LineLayer("lyr_moyorie_lines_rail_outline", SRC_LINES_MAIN)
                        .withProperties(
                            lineColor(Expression.get("outlineColor")),
                            lineWidth(MapGeoJsonBuilder.MAPLIBRE_RAIL_OUTLINE_WIDTH),
                            lineOpacity(1.0f),
                        )
                        .withFilter(railKindFilter),
                )
            }
            if (style.getLayer("lyr_moyorie_lines_rail_casing") == null) {
                style.addLayer(
                    LineLayer("lyr_moyorie_lines_rail_casing", SRC_LINES_MAIN)
                        .withProperties(
                            lineColor(Expression.get("bandColor")),
                            lineWidth(MapGeoJsonBuilder.MAPLIBRE_RAIL_BAND_WIDTH),
                            lineOpacity(1.0f),
                        )
                        .withFilter(railKindFilter),
                )
            }
            if (style.getLayer("lyr_moyorie_lines_main") == null) {
                style.addLayer(
                    LineLayer("lyr_moyorie_lines_main", SRC_LINES_MAIN)
                        .withProperties(
                            lineColor(Expression.get("color")),
                            lineWidth(MapGeoJsonBuilder.MAPLIBRE_OTHER_LINE_WIDTH),
                            lineOpacity(0.9f),
                        )
                        .withFilter(
                            Expression.all(
                                Expression.neq(Expression.get("kind"), Expression.literal("JR")),
                                Expression.neq(Expression.get("kind"), Expression.literal("SHINKANSEN")),
                            ),
                        ),
                )
            }
            if (style.getLayer("lyr_moyorie_lines_rail_dash") == null) {
                style.addLayer(
                    LineLayer("lyr_moyorie_lines_rail_dash", SRC_LINES_MAIN)
                        .withProperties(
                            lineColor(Expression.get("color")),
                            lineWidth(MapGeoJsonBuilder.MAPLIBRE_RAIL_BAND_WIDTH),
                            // Dash 6x / gap 3x the band width
                            // (dasharray units are line-width multiples).
                            lineDasharray(
                                arrayOf(
                                    MapGeoJsonBuilder.RAIL_DASH_WIDTH_MULTIPLE,
                                    MapGeoJsonBuilder.RAIL_GAP_WIDTH_MULTIPLE,
                                ),
                            ),
                            lineOpacity(1.0f),
                        )
                        .withFilter(railKindFilter),
                )
            }
            if (style.getLayer("lyr_moyorie_lines_extra") == null) {
                style.addLayer(
                    LineLayer("lyr_moyorie_lines_extra", SRC_LINES_EXTRA).withProperties(
                        lineColor(Expression.get("color")),
                        lineWidth(2.2f),
                        lineDasharray(arrayOf(2.0f, 2.0f)),
                        lineOpacity(0.75f),
                    ),
                )
            }
            // Dual Voronoi: real-distance diagram below, game-spec above
            // (game-spec is the default judgment diagram). Fills for both
            // sit below both boundary layers so neither diagram's fill can
            // wash out the other's lines. Only the judgment diagram's
            // GeoJSON carries fill/emphasis properties; the other side is
            // plain boundaries in its configured colour.
            if (style.getLayer("lyr_moyorie_voronoi_real_fill") == null) {
                style.addLayer(
                    FillLayer("lyr_moyorie_voronoi_real_fill", SRC_VORONOI_REAL).withProperties(
                        fillColor(Expression.get("fillColor")),
                        fillOpacity(Expression.get("fillOpacity")),
                    ),
                )
            }
            if (style.getLayer("lyr_moyorie_voronoi_fill") == null) {
                style.addLayer(
                    FillLayer("lyr_moyorie_voronoi_fill", SRC_VORONOI_GAME).withProperties(
                        fillColor(Expression.get("fillColor")),
                        fillOpacity(Expression.get("fillOpacity")),
                    ),
                )
            }
            if (style.getLayer("lyr_moyorie_voronoi_real_line") == null) {
                style.addLayer(
                    LineLayer("lyr_moyorie_voronoi_real_line", SRC_VORONOI_REAL).withProperties(
                        lineColor(Expression.get("boundaryColor")),
                        lineWidth(Expression.get("boundaryWidth")),
                        lineOpacity(Expression.get("boundaryOpacity")),
                    ),
                )
            }
            if (style.getLayer("lyr_moyorie_voronoi_line") == null) {
                style.addLayer(
                    LineLayer("lyr_moyorie_voronoi_line", SRC_VORONOI_GAME).withProperties(
                        lineColor(Expression.get("boundaryColor")),
                        lineWidth(Expression.get("boundaryWidth")),
                        lineOpacity(Expression.get("boundaryOpacity")),
                    ),
                )
            }
            if (style.getLayer("lyr_moyorie_track") == null) {
                style.addLayer(
                    LineLayer("lyr_moyorie_track", SRC_TRACK).withProperties(
                        lineColor(Color.parseColor("#00ACC1")),
                        lineWidth(3.5f),
                        lineOpacity(0.85f),
                    ),
                )
            }
            if (style.getLayer("lyr_moyorie_radar") == null) {
                style.addLayer(
                    LineLayer("lyr_moyorie_radar", SRC_RADAR).withProperties(
                        lineColor(Color.parseColor("#1E88E5")),
                        lineWidth(1.4f),
                        lineDasharray(arrayOf(3.0f, 2.0f)),
                        lineOpacity(0.6f),
                    ),
                )
            }
            if (style.getLayer("lyr_moyorie_pin_rings") == null) {
                // Designated-station ring (attribute mode); ringAlpha hides
                // pins without a ring, so no layer filter is needed.
                style.addLayer(
                    CircleLayer("lyr_moyorie_pin_rings", SRC_PINS).withProperties(
                        circleColor(Color.TRANSPARENT),
                        circleOpacity(0.0f),
                        circleRadius(Expression.get("ringRadius")),
                        circleStrokeColor(Expression.get("ringColor")),
                        circleStrokeWidth(2.4f),
                        circleStrokeOpacity(Expression.get("ringAlpha")),
                    ),
                )
            }
            if (style.getLayer("lyr_moyorie_pins") == null) {
                style.addLayer(
                    CircleLayer("lyr_moyorie_pins", SRC_PINS).withProperties(
                        circleColor(Expression.get("color")),
                        circleOpacity(Expression.get("alpha")),
                        circleRadius(Expression.get("radius")),
                        circleStrokeColor(Expression.get("stroke")),
                        circleStrokeWidth(Expression.get("strokeWidth")),
                    ),
                )
            }
            if (style.getLayer("lyr_moyorie_pin_center_dots") == null) {
                // Accessed-station centre dot (attribute mode), above the
                // pin fill and well inside the designated ring;
                // centerDotAlpha hides pins without a dot.
                style.addLayer(
                    CircleLayer("lyr_moyorie_pin_center_dots", SRC_PINS).withProperties(
                        circleColor(Expression.get("centerDotColor")),
                        circleOpacity(Expression.get("centerDotAlpha")),
                        circleRadius(Expression.get("centerDotRadius")),
                        circleStrokeColor(Color.WHITE),
                        circleStrokeWidth(Expression.get("centerDotStrokeWidth")),
                        circleStrokeOpacity(Expression.get("centerDotAlpha")),
                    ),
                )
            }
            if (style.getLayer("lyr_moyorie_user_accuracy") == null) {
                style.addLayer(
                    FillLayer("lyr_moyorie_user_accuracy", SRC_USER_ACCURACY).withProperties(
                        fillColor(Color.parseColor("#4285F4")),
                        fillOpacity(0.18f),
                    ),
                )
            }
            if (style.getLayer("lyr_moyorie_user_dot") == null) {
                style.addLayer(
                    CircleLayer("lyr_moyorie_user_dot", SRC_USER_DOT).withProperties(
                        circleColor(Color.parseColor("#1A73E8")),
                        circleRadius(7.5f),
                        circleStrokeColor(Color.WHITE),
                        circleStrokeWidth(2.6f),
                    ),
                )
            }
        }

        const val SRC_USER_ACCURACY = "src_moyorie_user_accuracy"
        const val SRC_USER_DOT = "src_moyorie_user_dot"

        /**
         * Applies overlay data, rebuilding only the GeoJSON groups whose
         * inputs changed since [previous] (null = apply everything, e.g.
         * right after a style load). The diff rules live in [MapPayloadDiff]
         * and are shared with the Google renderer; rebuilding every source
         * on every recomposition was the main redraw cost while tracking.
         */
        fun applyOverlayData(style: Style, payload: MapOverlayPayload, previous: MapOverlayPayload? = null) {
            val diff = MapPayloadDiff.diff(previous, payload)
            if (diff.lines) {
                style.getSourceAs<GeoJsonSource>(SRC_LINES_MAIN)?.setGeoJson(
                    if (payload.showLinePolylines) {
                        MapGeoJsonBuilder.buildLinesGeoJson(payload.lineSegments, payload.isDarkTheme, extraOnly = false)
                    } else {
                        MapGeoJsonBuilder.EMPTY_COLLECTION
                    },
                )
                style.getSourceAs<GeoJsonSource>(SRC_LINES_EXTRA)?.setGeoJson(
                    if (payload.showLinePolylines) {
                        MapGeoJsonBuilder.buildLinesGeoJson(payload.lineSegments, payload.isDarkTheme, extraOnly = true)
                    } else {
                        MapGeoJsonBuilder.EMPTY_COLLECTION
                    },
                )
            }
            if (diff.voronoi) {
                // Each diagram shows its boundaries when the master toggle
                // and its own toggle are on. The judgment diagram is also
                // rendered (fill-only) when the accessed fill is on, even
                // if its boundary toggle is off; emphasis/accessed fill
                // never apply to the non-judgment diagram.
                fun voronoiGeoJson(kind: VoronoiDiagramKind): String {
                    val isJudgment = kind == payload.voronoiJudgmentKind
                    val showBoundary = payload.showVoronoi && when (kind) {
                        VoronoiDiagramKind.GAME_SPEC -> payload.voronoiShowGameSpec
                        VoronoiDiagramKind.REAL_DISTANCE -> payload.voronoiShowRealDistance
                    }
                    val cells = when (kind) {
                        VoronoiDiagramKind.GAME_SPEC -> payload.effectiveGameVoronoiCells
                        VoronoiDiagramKind.REAL_DISTANCE -> payload.effectiveRealVoronoiCells
                    }
                    if (!showBoundary && !(isJudgment && payload.voronoiAccessedFillEnabled)) {
                        return MapGeoJsonBuilder.EMPTY_COLLECTION
                    }
                    return MapGeoJsonBuilder.buildVoronoiGeoJson(
                        cells = cells,
                        nearestStationId = if (isJudgment) payload.nearestStationId else null,
                        selectedStationId = if (isJudgment) payload.selectedStationId else null,
                        accessedStationIds = if (isJudgment) payload.accessedStationIds else emptySet(),
                        accessedFillEnabled = isJudgment && payload.voronoiAccessedFillEnabled,
                        accessedFillColorHex = payload.voronoiAccessedFillColorHex,
                        accessedFillOpacity = payload.voronoiAccessedFillOpacity,
                        showBoundary = showBoundary,
                        normalBoundaryColorHex = when (kind) {
                            VoronoiDiagramKind.GAME_SPEC -> payload.voronoiGameColorHex
                            VoronoiDiagramKind.REAL_DISTANCE -> payload.voronoiRealColorHex
                        },
                    )
                }
                style.getSourceAs<GeoJsonSource>(SRC_VORONOI_GAME)
                    ?.setGeoJson(voronoiGeoJson(VoronoiDiagramKind.GAME_SPEC))
                style.getSourceAs<GeoJsonSource>(SRC_VORONOI_REAL)
                    ?.setGeoJson(voronoiGeoJson(VoronoiDiagramKind.REAL_DISTANCE))
            }
            if (diff.track) {
                style.getSourceAs<GeoJsonSource>(SRC_TRACK)?.setGeoJson(
                    MapGeoJsonBuilder.buildTrackGeoJson(payload.trackPoints),
                )
            }
            if (diff.radar) {
                style.getSourceAs<GeoJsonSource>(SRC_RADAR)?.setGeoJson(
                    if (payload.showDistanceCircles) {
                        MapGeoJsonBuilder.buildDistanceCirclesGeoJson(
                            center = payload.userLocation?.point,
                            intervalMeters = payload.distanceCircleIntervalMeters,
                            count = payload.distanceCircleCount,
                        )
                    } else {
                        MapGeoJsonBuilder.EMPTY_COLLECTION
                    },
                )
            }
            if (diff.pins) {
                style.getSourceAs<GeoJsonSource>(SRC_PINS)?.setGeoJson(
                    MapGeoJsonBuilder.buildPinsGeoJson(
                        pins = payload.pins,
                        isDarkTheme = payload.isDarkTheme,
                        mode = payload.pinColorMode,
                        outlineEnabled = payload.stationPinAttrAccessOutlineEnabled,
                    ),
                )
            }
            if (diff.userLocation) {
                style.getSourceAs<GeoJsonSource>(SRC_USER_ACCURACY)?.setGeoJson(
                    MapGeoJsonBuilder.buildUserLocationAccuracyGeoJson(payload.userLocation),
                )
                style.getSourceAs<GeoJsonSource>(SRC_USER_DOT)?.setGeoJson(
                    MapGeoJsonBuilder.buildUserLocationDotGeoJson(payload.userLocation),
                )
            }
        }
    }
}

@Module
@InstallIn(SingletonComponent::class)
abstract class CoreMapModule {
    @Binds
    @IntoSet
    abstract fun bindMapLibreRenderer(impl: MapLibreMapRenderer): MapRenderer
}
