package io.github.myurar1a.moyorie.di

import dagger.Binds
import dagger.Module
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import io.github.myurar1a.moyorie.core.privilege.NoOpPrivilegeExecutor
import io.github.myurar1a.moyorie.core.privilege.PrivilegeExecutor

@Module
@InstallIn(SingletonComponent::class)
abstract class StandardPrivilegeModule {
    @Binds
    abstract fun bindPrivilegeExecutor(impl: NoOpPrivilegeExecutor): PrivilegeExecutor
}
