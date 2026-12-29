package io.github.myurar1a.moyorie.di

import dagger.Binds
import dagger.Module
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import io.github.myurar1a.moyorie.core.location.AospLocationSource
import io.github.myurar1a.moyorie.core.location.LocationSource

@Module
@InstallIn(SingletonComponent::class)
abstract class FossLocationModule {
    @Binds
    abstract fun bindLocationSource(impl: AospLocationSource): LocationSource
}
