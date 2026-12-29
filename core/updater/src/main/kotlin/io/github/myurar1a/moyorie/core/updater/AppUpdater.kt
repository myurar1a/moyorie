package io.github.myurar1a.moyorie.core.updater

import javax.inject.Inject
import javax.inject.Singleton

interface AppUpdater {
    val isSupported: Boolean
    val channelName: String
}

@Singleton
class NoOpAppUpdater @Inject constructor() : AppUpdater {
    override val isSupported: Boolean = false
    override val channelName: String = "store"
}
