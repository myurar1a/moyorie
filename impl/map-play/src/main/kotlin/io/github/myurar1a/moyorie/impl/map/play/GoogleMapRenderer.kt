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
import io.github.myurar1a.moyorie.core.map.MapCallbacks
import io.github.myurar1a.moyorie.core.map.MapCameraState
import io.github.myurar1a.moyorie.core.map.MapGeoJsonBuilder
import io.github.myurar1a.moyorie.core.map.MapOverlayPayload
import io.github.myurar1a.moyorie.core.map.MapRenderer
import io.github.myurar1a.moyorie.core.map.MiniMapLifecycleBridge
import io.github.myurar1a.moyorie.core.map.MiniMapViewAdapter
import io.github.myurar1a.moyorie.core.map.StationPinKind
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
                    getMapAsync { gMap ->
                        googleMap = gMap
                        gMap.mapColorScheme = if (latestPayload.isDarkTheme) MapColorScheme.DARK else MapColorScheme.LIGHT
                        gMap.moveCamera(
                            CameraUpdateFactory.newLatLngZoom(
                                LatLng(latestPayload.camera.lat, latestPayload.camera.lng),
                                latestPayload.camera.zoom.toFloat(),
                            ),
                        )
                        gMap.setOnCameraIdleListener {
                            val pos = gMap.cameraPosition
                            latestCallbacks.onCameraMoved(
                                MapCameraState(
                                    lat = pos.target.latitude,
                                    lng = pos.target.longitude,
                                    zoom = pos.zoom.toDouble(),
                                    bearing = pos.bearing.toDouble(),
                                    followUser = false,
                                ),
                            )
                        }
                        gMap.setOnMapClickListener { latLng ->
                            val cluster = MapGeoJsonBuilder.resolveTappedCluster(
                                tapLat = latLng.latitude,
                                tapLng = latLng.longitude,
                                voronoiCells = latestPayload.voronoiCells,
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
                gMap.mapColorScheme = if (payload.isDarkTheme) MapColorScheme.DARK else MapColorScheme.LIGHT
                gMap.clear()

                // 2. Railway polylines
                if (payload.showLinePolylines) {
                    val dashPattern = listOf(Dash(14f), Gap(10f))
                    for (seg in payload.lineSegments) {
                        val pts = PolylineCodec.decode(seg.encodedCoords)
                        if (pts.size < 2) continue
                        val color = Color.parseColor(
                            MapGeoJsonBuilder.resolveLineColor(seg.colorHex, payload.isDarkTheme, seg.isExtra),
                        )
                        val opts = PolylineOptions()
                            .addAll(pts.map { LatLng(it.lat, it.lng) })
                            .color(color)
                            .width(if (seg.isExtra) 5f else 7f)
                        if (seg.isExtra) opts.pattern(dashPattern)
                        gMap.addPolyline(opts)
                    }
                }

                // 3. Voronoi cells
                if (payload.showVoronoi) {
                    for (cell in payload.voronoiCells) {
                        if (cell.polygon.size < 3) continue
                        val isNearest = payload.nearestStationId != null && payload.nearestStationId in cell.seed.memberStationIds
                        gMap.addPolygon(
                            PolygonOptions()
                                .addAll(cell.polygon.map { LatLng(it.lat, it.lng) })
                                .strokeColor(Color.parseColor("#607D8B"))
                                .strokeWidth(2.5f)
                                .fillColor(if (isNearest) Color.argb(42, 255, 143, 0) else Color.TRANSPARENT),
                        )
                    }
                }

                // 4. Track log
                if (payload.trackPoints.size >= 2) {
                    gMap.addPolyline(
                        PolylineOptions()
                            .addAll(payload.trackPoints.map { LatLng(it.lat, it.lng) })
                            .color(Color.parseColor("#00ACC1"))
                            .width(8f),
                    )
                }

                // 5. Radar circles
                if (payload.showRadarCircles) {
                    payload.userLocation?.let { user ->
                        listOf(500.0, 1_000.0, 2_000.0).forEach { r ->
                            gMap.addCircle(
                                CircleOptions()
                                    .center(LatLng(user.lat, user.lng))
                                    .radius(r)
                                    .strokeColor(Color.argb(150, 30, 136, 229))
                                    .strokeWidth(2.5f)
                                    .fillColor(Color.TRANSPARENT),
                            )
                        }
                    }
                }

                // 6. Station pins
                for (pin in payload.pins) {
                    val fill = Color.parseColor(MapGeoJsonBuilder.pinColor(pin.kind, pin.isNearest, payload.isDarkTheme))
                    val stroke = if (pin.kind == StationPinKind.EXTRA_CLOSED) Color.parseColor("#607D8B") else Color.WHITE
                    val radiusMeters = when {
                        pin.isNearest -> 55.0
                        pin.kind == StationPinKind.TARGET -> 45.0
                        else -> 32.0
                    }
                    gMap.addCircle(
                        CircleOptions()
                            .center(LatLng(pin.lat, pin.lng))
                            .radius(radiusMeters)
                            .fillColor(fill)
                            .strokeColor(stroke)
                            .strokeWidth(2f),
                    )
                }

                if (payload.camera.followUser) {
                    gMap.animateCamera(
                        CameraUpdateFactory.newLatLngZoom(
                            LatLng(payload.camera.lat, payload.camera.lng),
                            payload.camera.zoom.toFloat(),
                        ),
                    )
                }
            },
        )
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
