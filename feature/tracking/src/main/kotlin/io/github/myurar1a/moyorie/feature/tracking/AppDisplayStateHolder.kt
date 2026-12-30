package io.github.myurar1a.moyorie.feature.tracking

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Pure banner-suppression decision.
 *
 * The banner overlay is suppressed only while this app itself is in the
 * foreground AND fullscreen mode is active: the fullscreen map already
 * shows the nearest station, so the floating banner would only cover it.
 * In every other combination (background, or foreground without
 * fullscreen) the banner shows as before.
 *
 * This is display suppression of an already-available banner. It is a
 * different rule from the strict no-fallback rule (docs/04 section 2.2):
 * when the overlay permission is missing, the banner must still never fall
 * back to a heads-up notification.
 */
object BannerSuppressionPolicy {
    fun shouldSuppressBanner(
        isAppInForeground: Boolean,
        isFullscreen: Boolean,
    ): Boolean = isAppInForeground && isFullscreen
}

/** Foreground/fullscreen state of this app, as last reported by the UI. */
data class AppDisplayState(
    val isAppInForeground: Boolean = false,
    val isFullscreen: Boolean = false,
) {
    val shouldSuppressBanner: Boolean
        get() = BannerSuppressionPolicy.shouldSuppressBanner(isAppInForeground, isFullscreen)
}

/**
 * Hand-off point for the app's foreground + fullscreen state.
 *
 * The UI side (app/home) owns the truth: it writes here whenever the
 * activity foreground state or the effective fullscreen state changes.
 * The tracking side (overlay banner) only reads. Neither side needs to
 * know about the other's internals.
 *
 * Writer contract for app/home:
 * - Call [setAppInForeground] from the activity lifecycle (true on
 *   start/resume, false on stop). Multi-window/bubble visibility counts
 *   as foreground while the activity is started.
 * - Call [setFullscreen] whenever the effective fullscreen state changes
 *   (manual toggle, multi-window auto entry/exit, back-press exit, tab
 *   switch exit). Report the effective state, not the raw toggle.
 * - On process start both default to false, so banners are never
 *   suppressed until the UI reports otherwise.
 */
@Singleton
class AppDisplayStateHolder @Inject constructor() {
    private val _state = MutableStateFlow(AppDisplayState())
    val state: StateFlow<AppDisplayState> = _state.asStateFlow()

    fun setAppInForeground(isAppInForeground: Boolean) {
        _state.update { it.copy(isAppInForeground = isAppInForeground) }
    }

    fun setFullscreen(isFullscreen: Boolean) {
        _state.update { it.copy(isFullscreen = isFullscreen) }
    }

    /** Updates both fields atomically; null leaves a field unchanged. */
    fun update(
        isAppInForeground: Boolean? = null,
        isFullscreen: Boolean? = null,
    ) {
        _state.update { current ->
            current.copy(
                isAppInForeground = isAppInForeground ?: current.isAppInForeground,
                isFullscreen = isFullscreen ?: current.isFullscreen,
            )
        }
    }

    fun shouldSuppressBanner(): Boolean = _state.value.shouldSuppressBanner
}
