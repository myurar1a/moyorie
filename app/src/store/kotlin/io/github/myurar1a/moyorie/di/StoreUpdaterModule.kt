package io.github.myurar1a.moyorie.di

import dagger.Binds
import dagger.Module
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import io.github.myurar1a.moyorie.core.updater.AppUpdater
import io.github.myurar1a.moyorie.core.updater.NoOpAppUpdater

@Module
@InstallIn(SingletonComponent::class)
abstract class StoreUpdaterModule {
    @Binds
    abstract fun bindAppUpdater(impl: NoOpAppUpdater): AppUpdater
}
