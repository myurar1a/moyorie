package io.github.myurar1a.moyorie.core.database.di

import android.content.Context
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import io.github.myurar1a.moyorie.core.database.backup.BackupManager
import io.github.myurar1a.moyorie.core.database.backup.CsvStationImporter
import io.github.myurar1a.moyorie.core.database.preferences.AppSettingsDataStore
import io.github.myurar1a.moyorie.core.database.preferences.DeviceLocalStateDataSource
import io.github.myurar1a.moyorie.core.database.station.StationDatabaseHolder
import io.github.myurar1a.moyorie.core.database.user.TrackLogMaintenanceManager
import io.github.myurar1a.moyorie.core.database.user.UserDao
import io.github.myurar1a.moyorie.core.database.user.UserDatabase
import javax.inject.Singleton

@Module
@InstallIn(SingletonComponent::class)
object DatabaseModule {
    const val SEED_ASSET_PATH = "db/station_seed.db"

    @Provides
    @Singleton
    fun provideStationDatabaseHolder(
        @ApplicationContext context: Context,
    ): StationDatabaseHolder = StationDatabaseHolder(
        context = context,
        seedAssetPath = SEED_ASSET_PATH,
    )

    @Provides
    @Singleton
    fun provideUserDatabase(
        @ApplicationContext context: Context,
    ): UserDatabase = UserDatabase.create(context)

    @Provides
    @Singleton
    fun provideUserDao(userDatabase: UserDatabase): UserDao = userDatabase.userDao()

    @Provides
    @Singleton
    fun provideAppSettingsDataStore(
        @ApplicationContext context: Context,
    ): AppSettingsDataStore = AppSettingsDataStore(context)

    @Provides
    @Singleton
    fun provideDeviceLocalStateDataSource(
        @ApplicationContext context: Context,
    ): DeviceLocalStateDataSource = DeviceLocalStateDataSource(context)

    @Provides
    @Singleton
    fun provideTrackLogMaintenanceManager(
        userDatabase: UserDatabase,
        deviceLocalStateDataSource: DeviceLocalStateDataSource,
    ): TrackLogMaintenanceManager = TrackLogMaintenanceManager(
        userDatabase = userDatabase,
        deviceLocalState = deviceLocalStateDataSource,
    )

    @Provides
    @Singleton
    fun provideBackupManager(
        userDatabase: UserDatabase,
        appSettingsDataStore: AppSettingsDataStore,
    ): BackupManager = BackupManager(userDatabase, appSettingsDataStore)

    @Provides
    @Singleton
    fun provideCsvStationImporter(): CsvStationImporter = CsvStationImporter()
}
