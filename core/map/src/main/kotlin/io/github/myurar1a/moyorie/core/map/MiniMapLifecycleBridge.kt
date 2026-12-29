package io.github.myurar1a.moyorie.core.map

/**
 * Adapter hiding MapLibre's [org.maplibre.android.maps.MapView] so [MiniMapLifecycleBridge]
 * is 100% unit-testable without native libraries.
 */
interface MiniMapViewAdapter {
    fun onCreate()
    fun onStart()
    fun onResume()
    fun onPause()
    fun onStop()
    fun onDestroy()
    fun onLowMemory()
}

/**
 * Enforces strict monotonic, duplicate-free lifecycle forwarding to [MiniMapViewAdapter]:
 *   Forward : DESTROYED/INITIALIZED -> onCreate -> CREATED -> onStart -> STARTED -> onResume -> RESUMED
 *   Backward: RESUMED -> onPause -> STARTED -> onStop -> CREATED -> onDestroy -> DESTROYED
 *
 * Per docs/04 §2.3, ACTION_SCREEN_OFF MUST be funneled through `OverlayLifecycleOwner`
 * state transitions into [moveToState] rather than calling `mapView.onPause()` directly.
 */
class MiniMapLifecycleBridge(
    private val adapter: MiniMapViewAdapter,
) {
    enum class Stage(val level: Int) {
        DESTROYED(0),
        CREATED(1),
        STARTED(2),
        RESUMED(3),
    }

    var currentStage: Stage = Stage.DESTROYED
        private set

    fun moveToStage(target: Stage) {
        while (currentStage.level < target.level) {
            currentStage = when (currentStage) {
                Stage.DESTROYED -> {
                    adapter.onCreate()
                    Stage.CREATED
                }
                Stage.CREATED -> {
                    adapter.onStart()
                    Stage.STARTED
                }
                Stage.STARTED -> {
                    adapter.onResume()
                    Stage.RESUMED
                }
                Stage.RESUMED -> Stage.RESUMED
            }
        }
        while (currentStage.level > target.level) {
            currentStage = when (currentStage) {
                Stage.RESUMED -> {
                    adapter.onPause()
                    Stage.STARTED
                }
                Stage.STARTED -> {
                    adapter.onStop()
                    Stage.CREATED
                }
                Stage.CREATED -> {
                    adapter.onDestroy()
                    Stage.DESTROYED
                }
                Stage.DESTROYED -> Stage.DESTROYED
            }
        }
    }

    fun onLowMemory() {
        if (currentStage != Stage.DESTROYED) {
            adapter.onLowMemory()
        }
    }
}
