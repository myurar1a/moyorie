package io.github.myurar1a.moyorie.impl.updater.github

import dagger.Binds
import dagger.Module
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import io.github.myurar1a.moyorie.core.updater.AppUpdater
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class GithubAppUpdaterStub @Inject constructor() : AppUpdater {
    override val isSupported: Boolean = true
    override val channelName: String = "github-direct"
}

@Module
@InstallIn(SingletonComponent::class)
abstract class GithubUpdaterModule {
    @Binds
    abstract fun bindAppUpdater(impl: GithubAppUpdaterStub): AppUpdater
}
