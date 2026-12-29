package io.github.myurar1a.moyorie.impl.privilege.privileged

import dagger.Binds
import dagger.Module
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import io.github.myurar1a.moyorie.core.privilege.PrivilegeExecutor
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class PrivilegedExecutorStub @Inject constructor() : PrivilegeExecutor {
    override val isSupported: Boolean = true
    override val backendName: String = "privileged-stub"
}

@Module
@InstallIn(SingletonComponent::class)
abstract class PrivilegedModule {
    @Binds
    abstract fun bindPrivilegeExecutor(impl: PrivilegedExecutorStub): PrivilegeExecutor
}
