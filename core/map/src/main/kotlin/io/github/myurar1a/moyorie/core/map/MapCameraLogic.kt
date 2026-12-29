package io.github.myurar1a.moyorie.core.map

import io.github.myurar1a.moyorie.core.model.BoundingBox
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.pow

/**
 * Pure camera/viewport decisions shared by both renderers and the Home
 * ViewModel, kept Android-free so they are unit-testable.
 */
object MapCameraLogic {

    /** ~1 m at Japanese latitudes; below this a camera target counts as unchanged. */
    const val TARGET_EPSILON_DEG = 1e-5
    const val ZOOM_EPSILON = 0.01
    const val BEARING_EPSILON_DEG = 0.5

    /** True when [command] has not been applied by this renderer yet. */
    fun shouldApplyCommand(lastAppliedSequence: Long?, command: MapCameraCommand?): Boolean =
        command != null && command.sequence != lastAppliedSequence

    /**
     * True when moving from the map's current position to [target] would be
     * visible. Renderers use this to avoid restarting a follow animation on
     * every recomposition / overlay refresh with an unchanged target.
     */
    fun cameraDiffers(
        currentLat: Double,
        currentLng: Double,
        currentZoom: Double,
        currentBearing: Double,
        target: MapCameraState,
    ): Boolean =
        abs(currentLat - target.lat) > TARGET_EPSILON_DEG ||
            abs(currentLng - target.lng) > TARGET_EPSILON_DEG ||
            abs(currentZoom - target.zoom) > ZOOM_EPSILON ||
            bearingDifference(currentBearing, target.bearing) > BEARING_EPSILON_DEG

    fun bearingDifference(a: Double, b: Double): Double {
        var diff = abs(a - b) % 360.0
        if (diff > 180.0) diff = 360.0 - diff
        return diff
    }

    /** True when [next] differs enough from [previous] to be worth a data refresh. */
    fun boundsChanged(previous: BoundingBox?, next: BoundingBox): Boolean {
        if (previous == null) return true
        val latSpan = (previous.maxLat - previous.minLat).coerceAtLeast(1e-6)
        val lngSpan = (previous.maxLng - previous.minLng).coerceAtLeast(1e-6)
        // Ignore sub-2%-of-span jitter (idle events after tiny animations).
        return abs(previous.minLat - next.minLat) > latSpan * 0.02 ||
            abs(previous.maxLat - next.maxLat) > latSpan * 0.02 ||
            abs(previous.minLng - next.minLng) > lngSpan * 0.02 ||
            abs(previous.maxLng - next.maxLng) > lngSpan * 0.02
    }

    fun isUsableBounds(bounds: BoundingBox?): Boolean =
        bounds != null &&
            bounds.minLat.isFinite() && bounds.maxLat.isFinite() &&
            bounds.minLng.isFinite() && bounds.maxLng.isFinite() &&
            bounds.maxLat > bounds.minLat && bounds.maxLng > bounds.minLng &&
            bounds.minLat >= -90.0 && bounds.maxLat <= 90.0

    /**
     * Fallback visible-region estimate used only until a renderer reports its
     * actual visible bounds. Web-Mercator: at zoom z the world is
     * `tileSizeDp * 2^z` dp wide for 360 degrees of longitude; latitude span
     * shrinks by cos(lat) under Mercator projection. MapLibre uses 512dp
     * tiles, Google Maps 256dp; 512 (the default engine) is assumed here and
     * the result is replaced by measured bounds on the first camera idle.
     */
    fun estimateVisibleBounds(
        camera: MapCameraState,
        widthDp: Double = 400.0,
        heightDp: Double = 800.0,
        tileSizeDp: Double = 512.0,
    ): BoundingBox {
        val zoom = camera.zoom.coerceIn(3.0, 20.0)
        val worldDp = tileSizeDp * 2.0.pow(zoom)
        val lngSpan = (widthDp / worldDp * 360.0).coerceIn(0.001, 180.0)
        val cosLat = cos(Math.toRadians(camera.lat.coerceIn(-85.0, 85.0))).coerceAtLeast(0.05)
        val latSpan = (heightDp / worldDp * 360.0 * cosLat).coerceIn(0.001, 120.0)
        return BoundingBox(
            minLat = (camera.lat - latSpan / 2).coerceAtLeast(-90.0),
            maxLat = (camera.lat + latSpan / 2).coerceAtMost(90.0),
            minLng = camera.lng - lngSpan / 2,
            maxLng = camera.lng + lngSpan / 2,
        )
    }
}
