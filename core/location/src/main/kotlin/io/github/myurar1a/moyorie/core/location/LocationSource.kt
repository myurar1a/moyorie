package io.github.myurar1a.moyorie.core.location

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.Looper
import androidx.core.content.ContextCompat
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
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
    fun observeLocations(config: LocationStreamConfig): Flow<LocationFix>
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
        val providers = manager?.allProviders.orEmpty()
        val enabled = manager?.getProviders(true).orEmpty()
        return LocationAvailability(
            isAvailable = hasFine && manager != null && enabled.isNotEmpty(),
            hasFinePermission = hasFine,
            hasBackgroundPermission = hasBg,
            activeProviders = providers,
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
    override fun observeLocations(config: LocationStreamConfig): Flow<LocationFix> = callbackFlow {
        val manager = locationManager
        if (manager == null || !hasPermission(Manifest.permission.ACCESS_FINE_LOCATION)) {
            close()
            return@callbackFlow
        }

        val minInterval = config.minUpdateIntervalMs()
        val providers = selectProviders(manager)
        if (providers.isEmpty()) {
            close()
            return@callbackFlow
        }

        var lastEmitted: Location? = null
        val listener = LocationListener { location ->
            if (shouldAcceptFix(lastEmitted, location)) {
                lastEmitted = location
                trySend(location.toFix())
            }
        }

        for (provider in providers) {
            runCatching {
                manager.requestLocationUpdates(
                    provider,
                    minInterval,
                    config.minDistanceMeters,
                    listener,
                    Looper.getMainLooper(),
                )
            }
        }

        awaitClose {
            runCatching { manager.removeUpdates(listener) }
        }
    }

    private fun selectProviders(manager: LocationManager): List<String> {
        val all = manager.allProviders
        return when {
            all.contains(LocationManager.FUSED_PROVIDER) -> listOf(LocationManager.FUSED_PROVIDER)
            else -> listOf(LocationManager.GPS_PROVIDER, LocationManager.NETWORK_PROVIDER).filter { it in all }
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
