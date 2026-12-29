package io.github.myurar1a.moyorie.core.location

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow
import javax.inject.Inject
import javax.inject.Singleton

data class LocationFix(
    val lat: Double,
    val lng: Double,
    val accuracyMeters: Float,
    val elapsedRealtimeNanos: Long,
)

data class LocationStreamConfig(
    val minIntervalMs: Long = 3_000L,
    val minDistanceMeters: Float = 10f,
)

interface LocationSource {
    val id: String
    fun observeLocations(config: LocationStreamConfig): Flow<LocationFix>
}

@Singleton
class AospLocationSource @Inject constructor() : LocationSource {
    override val id: String = "aosp"
    override fun observeLocations(config: LocationStreamConfig): Flow<LocationFix> = emptyFlow()
}
