package io.github.myurar1a.moyorie.impl.location.play

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.location.Location
import android.os.Looper
import androidx.core.content.ContextCompat
import com.google.android.gms.common.ConnectionResult
import com.google.android.gms.common.GoogleApiAvailability
import com.google.android.gms.location.LocationCallback
import com.google.android.gms.location.LocationRequest
import com.google.android.gms.location.LocationResult
import com.google.android.gms.location.LocationServices
import com.google.android.gms.location.Priority
import dagger.Binds
import dagger.Module
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import io.github.myurar1a.moyorie.core.location.AospLocationSource
import io.github.myurar1a.moyorie.core.location.LocationAvailability
import io.github.myurar1a.moyorie.core.location.LocationFix
import io.github.myurar1a.moyorie.core.location.LocationSource
import io.github.myurar1a.moyorie.core.location.LocationStreamConfig
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.suspendCancellableCoroutine
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.coroutines.resume

/**
 * Google Play Services [FusedLocationProviderClient] implementation (`play` flavors only).
 * Automatically falls back to [AospLocationSource] when GMS is disabled or unavailable.
 */
@Singleton
class PlayFusedLocationSource @Inject constructor(
    @ApplicationContext private val context: Context,
    private val aospFallback: AospLocationSource,
) : LocationSource {
    override val id: String
        get() = if (isGmsAvailable()) "play-fused" else "play-fused(fallback:${aospFallback.id})"

    private val fusedClient by lazy { LocationServices.getFusedLocationProviderClient(context) }

    override fun inspectAvailability(): LocationAvailability {
        if (!isGmsAvailable()) return aospFallback.inspectAvailability()
        val hasFine = hasPermission(Manifest.permission.ACCESS_FINE_LOCATION)
        val hasBg = hasPermission(Manifest.permission.ACCESS_BACKGROUND_LOCATION)
        return LocationAvailability(
            isAvailable = hasFine,
            hasFinePermission = hasFine,
            hasBackgroundPermission = hasBg,
            activeProviders = listOf("gms-fused"),
        )
    }

    @SuppressLint("MissingPermission")
    override suspend fun getLastKnownLocation(): LocationFix? {
        if (!isGmsAvailable()) return aospFallback.getLastKnownLocation()
        if (!hasPermission(Manifest.permission.ACCESS_FINE_LOCATION)) return null
        return runCatching {
            suspendCancellableCoroutine<LocationFix?> { cont ->
                fusedClient.lastLocation
                    .addOnSuccessListener { loc ->
                        if (cont.isActive) cont.resume(loc?.toFix())
                    }
                    .addOnFailureListener {
                        if (cont.isActive) cont.resume(null)
                    }
            }
        }.getOrNull() ?: aospFallback.getLastKnownLocation()
    }

    @SuppressLint("MissingPermission")
    override fun observeLocations(config: LocationStreamConfig): Flow<LocationFix> {
        if (!isGmsAvailable()) return aospFallback.observeLocations(config)
        return callbackFlow {
            if (!hasPermission(Manifest.permission.ACCESS_FINE_LOCATION)) {
                close()
                return@callbackFlow
            }
            val request = LocationRequest.Builder(Priority.PRIORITY_HIGH_ACCURACY, config.minIntervalMs)
                .setMinUpdateIntervalMillis(config.minUpdateIntervalMs())
                .setMinUpdateDistanceMeters(config.minDistanceMeters)
                .build()

            val callback = object : LocationCallback() {
                override fun onLocationResult(result: LocationResult) {
                    result.lastLocation?.let { trySend(it.toFix()) }
                }
            }

            try {
                fusedClient.requestLocationUpdates(request, callback, Looper.getMainLooper())
                    .addOnFailureListener { close() }
            } catch (_: SecurityException) {
                close()
                return@callbackFlow
            }

            awaitClose {
                runCatching { fusedClient.removeLocationUpdates(callback) }
            }
        }
    }

    private fun isGmsAvailable(): Boolean = runCatching {
        GoogleApiAvailability.getInstance().isGooglePlayServicesAvailable(context) == ConnectionResult.SUCCESS
    }.getOrDefault(false)

    private fun hasPermission(permission: String): Boolean =
        ContextCompat.checkSelfPermission(context, permission) == PackageManager.PERMISSION_GRANTED

    private fun Location.toFix(): LocationFix = LocationFix(
        lat = latitude,
        lng = longitude,
        accuracyMeters = if (hasAccuracy()) accuracy else Float.POSITIVE_INFINITY,
        elapsedRealtimeNanos = elapsedRealtimeNanos,
        speedMps = if (hasSpeed()) speed else null,
        timeMs = time,
        provider = provider ?: "gms-fused",
    )
}

@Module
@InstallIn(SingletonComponent::class)
abstract class PlayLocationModule {
    @Binds
    abstract fun bindLocationSource(impl: PlayFusedLocationSource): LocationSource
}
