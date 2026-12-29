package io.github.myurar1a.moyorie.core.network.di

import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import io.github.myurar1a.moyorie.core.database.preferences.DeviceLocalStateDataSource
import io.github.myurar1a.moyorie.core.network.StationDbEtlClient
import okhttp3.OkHttpClient
import javax.inject.Singleton

@Module
@InstallIn(SingletonComponent::class)
object NetworkModule {
    const val USER_AGENT = "Moyorie/0.1.0 (https://github.com/myurar1a/moyorie)"

    @Provides
    @Singleton
    fun provideOkHttpClient(): OkHttpClient = OkHttpClient.Builder().build()

    @Provides
    @Singleton
    fun provideStationDbEtlClient(
        okHttpClient: OkHttpClient,
        deviceLocalStateDataSource: DeviceLocalStateDataSource,
    ): StationDbEtlClient = StationDbEtlClient(
        okHttpClient = okHttpClient,
        userAgent = USER_AGENT,
        deviceLocalState = deviceLocalStateDataSource,
    )
}
