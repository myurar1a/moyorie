package io.github.myurar1a.moyorie.core.location

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.CancellationSignal
import android.os.Looper
import java.util.function.Consumer
import androidx.core.content.ContextCompat
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.coroutines.resume
import javax.inject.Inject
import javax.inject.Singleton

data class LocationFix(
    val lat: Double,
    val lng: Double,
    val accuracyMeters: Float,
    val elapsedRealtimeNanos: Long,
    val speedMps: Float? = null,
    val timeMs: Long = System.currentTimeMillis(),
    val provider: String? = null,
)

data class LocationStreamConfig(
    val minIntervalMs: Long = 3_000L,
    val minDistanceMeters: Float = 10f,
) {
    /** Per docs/03 §1: OS fast-path interval floor is half the target interval, minimum 100ms. */
    fun minUpdateIntervalMs(): Long = (minIntervalMs / 2L).coerceAtLeast(100L)
}

data class LocationAvailability(
    val isAvailable: Boolean,
    val hasFinePermission: Boolean,
    val hasBackgroundPermission: Boolean,
    val activeProviders: List<String>,
)

interface LocationSource {
    val id: String

    /**
     * Location stream contract: the flow never completes normally while the
     * collector is active. Permission loss, no enabled provider, provider
     * shutdown, or a platform request failure must terminate the flow with
     * that exception as the cause, so the collector can surface the error and
     * re-subscribe instead of sitting in a silent "Running" state.
     */
    fun observeLocations(config: LocationStreamConfig): Flow<LocationFix>

    /**
     * One-shot current-location request (design §4.5), independent of any
     * tracking stream: it must not start/stop tracking, and its result is
     * for display only (never fed into recording/notification logic).
     * Returns null on timeout ([timeoutMs]), missing permission, no enabled
     * provider, or platform failure. Cancellation of the caller cancels the
     * underlying platform request.
     */
    suspend fun getCurrentLocation(timeoutMs: Long): LocationFix?

    suspend fun getLastKnownLocation(): LocationFix?
    fun inspectAvailability(): LocationAvailability
}

/**
 * Pure AOSP [LocationManager] implementation for `foss` (and GMS-unavailable fallback).
 * Prefers API 31+ `LocationManager.FUSED_PROVIDER`; falls back to arbitrating
 * `GPS_PROVIDER` + `NETWORK_PROVIDER`.
 */
@Singleton
class AospLocationSource @Inject constructor(
    @ApplicationContext private val context: Context,
) : LocationSource {
    override val id: String = "aosp"

    private val locationManager: LocationManager?
        get() = ContextCompat.getSystemService(context, LocationManager::class.java)

    override fun inspectAvailability(): LocationAvailability {
        val manager = locationManager
        val hasFine = hasPermission(Manifest.permission.ACCESS_FINE_LOCATION)
        val hasBg = hasPermission(Manifest.permission.ACCESS_BACKGROUND_LOCATION)
        val enabled = manager?.getProviders(true).orEmpty()
        return LocationAvailability(
            isAvailable = hasFine && manager != null && enabled.isNotEmpty(),
            hasFinePermission = hasFine,
            hasBackgroundPermission = hasBg,
            // "Active" means currently enabled, not merely present on the device.
            activeProviders = enabled,
        )
    }

    @SuppressLint("MissingPermission")
    override suspend fun getLastKnownLocation(): LocationFix? {
        if (!hasPermission(Manifest.permission.ACCESS_FINE_LOCATION)) return null
        val manager = locationManager ?: return null
        val candidates = buildList {
            for (provider in listOf(
                LocationManager.FUSED_PROVIDER,
                LocationManager.GPS_PROVIDER,
                LocationManager.NETWORK_PROVIDER,
            )) {
                if (manager.allProviders.contains(provider)) {
                    runCatching { manager.getLastKnownLocation(provider) }.getOrNull()?.let(this::add)
                }
            }
        }
        return candidates.maxByOrNull { it.elapsedRealtimeNanos }?.toFix()
    }

    @SuppressLint("MissingPermission")
    override suspend fun getCurrentLocation(timeoutMs: Long): LocationFix? {
        if (!hasPermission(Manifest.permission.ACCESS_FINE_LOCATION)) return null
        val manager = locationManager ?: return null
        val provider = selectProviders(manager).firstOrNull() ?: return null
        val cancellationSignal = CancellationSignal()
        return try {
            withTimeoutOrNull(timeoutMs.coerceAtLeast(1L)) {
                suspendCancellableCoroutine { cont ->
                    cont.invokeOnCancellation { cancellationSignal.cancel() }
                    try {
                        manager.getCurrentLocation(
                            provider,
                            cancellationSignal,
                            ContextCompat.getMainExecutor(context),
                            Consumer<Location> { location ->
                                if (cont.isActive) cont.resume(location?.toFix())
                            },
                        )
                    } catch (_: Exception) {
                        if (cont.isActive) cont.resume(null)
                    }
                }
            }
        } catch (e: CancellationException) {
            cancellationSignal.cancel()
            throw e
        }
    }

    @SuppressLint("MissingPermission")
    override fun observeLocations(config: LocationStreamConfig): Flow<LocationFix> = callbackFlow {
        val manager = locationManager
        if (manager == null) {
            close(IllegalStateException("LocationManagerが利用できません"))
            return@callbackFlow
        }
        if (!hasPermission(Manifest.permission.ACCESS_FINE_LOCATION)) {
            close(SecurityException("ACCESS_FINE_LOCATIONが許可されていません"))
            return@callbackFlow
        }

        val minInterval = config.minUpdateIntervalMs()
        val providers = selectProviders(manager)
        if (providers.isEmpty()) {
            // e.g. device location is OFF: FUSED_PROVIDER exists but is
            // disabled, so registering would succeed yet never emit.
            close(IllegalStateException("有効な位置情報プロバイダがありません（端末の位置情報がOFFの可能性）"))
            return@callbackFlow
        }

        var lastEmitted: Location? = null
        // Providers that are currently enabled. Callbacks arrive on the main
        // looper, so this set needs no synchronization.
        val enabledProviders = providers.toMutableSet()
        val listener = object : LocationListener {
            override fun onLocationChanged(location: Location) {
                if (shouldAcceptFix(lastEmitted, location)) {
                    // Only advance arbitration state when the fix was actually
                    // delivered; a dropped fix must not suppress the next one.
                    if (trySend(location.toFix()).isSuccess) {
                        lastEmitted = location
                    }
                }
            }

            override fun onProviderDisabled(provider: String) {
                enabledProviders.remove(provider)
                if (enabledProviders.isEmpty()) {
                    close(IllegalStateException("位置情報プロバイダが無効化されました: $provider"))
                }
            }

            override fun onProviderEnabled(provider: String) {
                if (provider in providers) enabledProviders.add(provider)
            }
        }

        var registered = 0
        var firstFailure: Exception? = null
        for (provider in providers) {
            try {
                manager.requestLocationUpdates(
                    provider,
                    minInterval,
                    config.minDistanceMeters,
                    listener,
                    Looper.getMainLooper(),
                )
                registered++
            } catch (e: Exception) {
                if (firstFailure == null) firstFailure = e
            }
        }
        if (registered == 0) {
            close(firstFailure ?: IllegalStateException("位置情報の購読を開始できませんでした"))
            return@callbackFlow
        }

        awaitClose {
            runCatching { manager.removeUpdates(listener) }
        }
    }

    /**
     * Enabled providers only. A present-but-disabled FUSED_PROVIDER (device
     * location OFF, or fused disabled by the OEM) must fall back to GPS /
     * NETWORK instead of registering a stream that never emits.
     */
    private fun selectProviders(manager: LocationManager): List<String> {
        val enabled = manager.getProviders(true).toSet()
        return when {
            LocationManager.FUSED_PROVIDER in enabled -> listOf(LocationManager.FUSED_PROVIDER)
            else -> listOf(LocationManager.GPS_PROVIDER, LocationManager.NETWORK_PROVIDER)
                .filter { it in enabled }
        }
    }

    private fun hasPermission(permission: String): Boolean =
        ContextCompat.checkSelfPermission(context, permission) == PackageManager.PERMISSION_GRANTED

    private fun Location.toFix(): LocationFix = LocationFix(
        lat = latitude,
        lng = longitude,
        accuracyMeters = if (hasAccuracy()) accuracy else Float.POSITIVE_INFINITY,
        elapsedRealtimeNanos = elapsedRealtimeNanos,
        speedMps = if (hasSpeed()) speed else null,
        timeMs = time,
        provider = provider,
    )

    companion object {
        private const val GPS_PREFERENCE_WINDOW_NS = 5_000_000_000L

        /** Simple arbitration when merging GPS + Network providers on devices without FUSED_PROVIDER. */
        internal fun shouldAcceptFix(previous: Location?, candidate: Location): Boolean {
            if (previous == null) return true
            val ageDeltaNs = candidate.elapsedRealtimeNanos - previous.elapsedRealtimeNanos
            if (ageDeltaNs > GPS_PREFERENCE_WINDOW_NS) return true
            if (ageDeltaNs < -GPS_PREFERENCE_WINDOW_NS) return false
            return candidate.accuracy <= previous.accuracy || candidate.provider == LocationManager.GPS_PROVIDER
        }
    }
}
