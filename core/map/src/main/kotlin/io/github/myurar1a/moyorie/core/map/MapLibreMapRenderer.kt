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
import org.maplibre.android.style.layers.PropertyFactory.circleRadius
import org.maplibre.android.style.layers.PropertyFactory.circleStrokeColor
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
        var loadedStyleUrl by remember { mutableStateOf<String?>(null) }
        var activeStyle by remember { mutableStateOf<Style?>(null) }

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

        AndroidView(
            modifier = modifier.fillMaxSize(),
            factory = {
                mapView.apply {
                    getMapAsync { map ->
                        mapInstance = map
                        map.moveCamera(
                            CameraUpdateFactory.newCameraPosition(
                                CameraPosition.Builder()
                                    .target(LatLng(latestPayload.camera.lat, latestPayload.camera.lng))
                                    .zoom(latestPayload.camera.zoom)
                                    .bearing(latestPayload.camera.bearing)
                                    .build(),
                            ),
                        )
                        map.addOnCameraIdleListener {
                            val pos = map.cameraPosition
                            val target = pos.target ?: return@addOnCameraIdleListener
                            latestCallbacks.onCameraMoved(
                                MapCameraState(
                                    lat = target.latitude,
                                    lng = target.longitude,
                                    zoom = pos.zoom,
                                    bearing = pos.bearing,
                                    followUser = false,
                                ),
                            )
                        }
                        map.addOnMapClickListener { latLng ->
                            val cluster = MapGeoJsonBuilder.resolveTappedCluster(
                                tapLat = latLng.latitude,
                                tapLng = latLng.longitude,
                                voronoiCells = latestPayload.voronoiCells,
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
                if (loadedStyleUrl != payload.styleUrl) {
                    loadedStyleUrl = payload.styleUrl
                    activeStyle = null
                    map.setStyle(Style.Builder().fromUri(payload.styleUrl)) { style ->
                        installOverlayLayers(style)
                        activeStyle = style
                        applyOverlayData(style, latestPayload)
                    }
                } else {
                    activeStyle?.let { style -> applyOverlayData(style, payload) }
                }
                if (payload.camera.followUser) {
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
            },
        )
    }

    companion object {
        const val SRC_LINES_MAIN = "src_moyorie_lines_main"
        const val SRC_LINES_EXTRA = "src_moyorie_lines_extra"
        const val SRC_VORONOI = "src_moyorie_voronoi"
        const val SRC_TRACK = "src_moyorie_track"
        const val SRC_RADAR = "src_moyorie_radar"
        const val SRC_PINS = "src_moyorie_pins"

        /**
         * Layer order strictly bottom-to-top per docs/04 §1.1:
         * 1. Base map -> 2. Railway lines -> 3. Voronoi -> 4. Track log -> 5. Radar -> 6. Station pins
         */
        fun installOverlayLayers(style: Style) {
            listOf(SRC_LINES_MAIN, SRC_LINES_EXTRA, SRC_VORONOI, SRC_TRACK, SRC_RADAR, SRC_PINS, SRC_USER_ACCURACY, SRC_USER_DOT).forEach { id ->
                if (style.getSource(id) == null) {
                    style.addSource(GeoJsonSource(id, MapGeoJsonBuilder.EMPTY_COLLECTION))
                }
            }

            if (style.getLayer("lyr_moyorie_lines_main") == null) {
                style.addLayer(
                    LineLayer("lyr_moyorie_lines_main", SRC_LINES_MAIN).withProperties(
                        lineColor(Expression.get("color")),
                        lineWidth(3.0f),
                        lineOpacity(0.9f),
                    ),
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
            if (style.getLayer("lyr_moyorie_voronoi_fill") == null) {
                style.addLayer(
                    FillLayer("lyr_moyorie_voronoi_fill", SRC_VORONOI).withProperties(
                        fillColor(
                            Expression.match(
                                Expression.get("role"),
                                Expression.color(Color.TRANSPARENT),
                                Expression.stop("selected", Expression.color(Color.parseColor("#00ACC1"))),
                                Expression.stop("nearest", Expression.color(Color.parseColor("#FF8F00"))),
                            ),
                        ),
                        fillOpacity(
                            Expression.match(
                                Expression.get("role"),
                                Expression.literal(0.0f),
                                Expression.stop("selected", Expression.literal(0.22f)),
                                Expression.stop("nearest", Expression.literal(0.16f)),
                            ),
                        ),
                    ),
                )
            }
            if (style.getLayer("lyr_moyorie_voronoi_line") == null) {
                style.addLayer(
                    LineLayer("lyr_moyorie_voronoi_line", SRC_VORONOI).withProperties(
                        lineColor(Color.parseColor("#607D8B")),
                        lineWidth(1.2f),
                        lineOpacity(0.6f),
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
            if (style.getLayer("lyr_moyorie_pins") == null) {
                style.addLayer(
                    CircleLayer("lyr_moyorie_pins", SRC_PINS).withProperties(
                        circleColor(Expression.get("color")),
                        circleRadius(Expression.get("radius")),
                        circleStrokeColor(Expression.get("stroke")),
                        circleStrokeWidth(1.6f),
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

        fun applyOverlayData(style: Style, payload: MapOverlayPayload) {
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
            style.getSourceAs<GeoJsonSource>(SRC_VORONOI)?.setGeoJson(
                if (payload.showVoronoi) {
                    MapGeoJsonBuilder.buildVoronoiGeoJson(
                        cells = payload.voronoiCells,
                        nearestStationId = payload.nearestStationId,
                        selectedStationId = payload.selectedStationId,
                    )
                } else {
                    MapGeoJsonBuilder.EMPTY_COLLECTION
                },
            )
            style.getSourceAs<GeoJsonSource>(SRC_TRACK)?.setGeoJson(
                MapGeoJsonBuilder.buildTrackGeoJson(payload.trackPoints),
            )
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
            style.getSourceAs<GeoJsonSource>(SRC_PINS)?.setGeoJson(
                MapGeoJsonBuilder.buildPinsGeoJson(payload.pins, payload.isDarkTheme),
            )
            style.getSourceAs<GeoJsonSource>(SRC_USER_ACCURACY)?.setGeoJson(
                MapGeoJsonBuilder.buildUserLocationAccuracyGeoJson(payload.userLocation),
            )
            style.getSourceAs<GeoJsonSource>(SRC_USER_DOT)?.setGeoJson(
                MapGeoJsonBuilder.buildUserLocationDotGeoJson(payload.userLocation),
            )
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
