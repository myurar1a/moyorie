package io.github.myurar1a.moyorie.feature.tracking.overlay

import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.ViewModelStoreOwner
import androidx.savedstate.SavedStateRegistry
import androidx.savedstate.SavedStateRegistryController
import androidx.savedstate.SavedStateRegistryOwner

/**
 * Lifecycle/SavedState/ViewModel owner for Service-hosted overlay `ComposeView`s.
 * Centralizes screen-off/detach state transitions so [io.github.myurar1a.moyorie.core.map.MiniMapLifecycleBridge]
 * receives strictly monotonic transitions.
 */
class OverlayLifecycleOwner :
    LifecycleOwner,
    ViewModelStoreOwner,
    SavedStateRegistryOwner {

    private val lifecycleRegistry = LifecycleRegistry(this)
    private val savedStateController = SavedStateRegistryController.create(this)
    private val store = ViewModelStore()

    override val lifecycle: Lifecycle get() = lifecycleRegistry
    override val savedStateRegistry: SavedStateRegistry get() = savedStateController.savedStateRegistry
    override val viewModelStore: ViewModelStore get() = store

    private var created = false

    fun moveTo(target: Lifecycle.State) {
        if (!created && target != Lifecycle.State.DESTROYED) {
            savedStateController.performAttach()
            savedStateController.performRestore(null)
            created = true
        }
        lifecycleRegistry.currentState = target
        if (target == Lifecycle.State.DESTROYED) {
            store.clear()
            created = false
        }
    }
}
