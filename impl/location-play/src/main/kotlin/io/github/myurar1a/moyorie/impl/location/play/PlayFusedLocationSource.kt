package io.github.myurar1a.moyorie.impl.location.play

import dagger.Binds
import dagger.Module
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import io.github.myurar1a.moyorie.core.location.LocationFix
import io.github.myurar1a.moyorie.core.location.LocationSource
import io.github.myurar1a.moyorie.core.location.LocationStreamConfig
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class PlayFusedLocationSource @Inject constructor() : LocationSource {
    override val id: String = "play-fused"
    override fun observeLocations(config: LocationStreamConfig): Flow<LocationFix> = emptyFlow()
}

@Module
@InstallIn(SingletonComponent::class)
abstract class PlayLocationModule {
    @Binds
    abstract fun bindLocationSource(impl: PlayFusedLocationSource): LocationSource
}
