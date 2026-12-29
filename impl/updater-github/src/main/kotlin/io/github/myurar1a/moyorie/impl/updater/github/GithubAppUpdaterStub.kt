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
    // Phase 5 not implemented yet: do not claim support, and do not declare
    // REQUEST_INSTALL_PACKAGES ahead of the installer code (docs/05).
    override val isSupported: Boolean = false
    override val channelName: String = "github-direct (未実装)"
}

@Module
@InstallIn(SingletonComponent::class)
abstract class GithubUpdaterModule {
    @Binds
    abstract fun bindAppUpdater(impl: GithubAppUpdaterStub): AppUpdater
}
