package io.github.myurar1a.moyorie.core.privilege

import javax.inject.Inject
import javax.inject.Singleton

interface PrivilegeExecutor {
    val isSupported: Boolean
    val backendName: String
}

@Singleton
class NoOpPrivilegeExecutor @Inject constructor() : PrivilegeExecutor {
    override val isSupported: Boolean = false
    override val backendName: String = "none"
}
