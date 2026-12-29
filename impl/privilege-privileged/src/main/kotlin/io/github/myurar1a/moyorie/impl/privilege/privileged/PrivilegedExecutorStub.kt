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
    // Phase 5 not implemented yet: do not claim support, and do not declare
    // the boot permission or libsu/Shizuku dependencies ahead of the code
    // that needs them (least privilege; see docs/03 section 4).
    override val isSupported: Boolean = false
    override val backendName: String = "privileged (未実装)"
}

@Module
@InstallIn(SingletonComponent::class)
abstract class PrivilegedModule {
    @Binds
    abstract fun bindPrivilegeExecutor(impl: PrivilegedExecutorStub): PrivilegeExecutor
}
