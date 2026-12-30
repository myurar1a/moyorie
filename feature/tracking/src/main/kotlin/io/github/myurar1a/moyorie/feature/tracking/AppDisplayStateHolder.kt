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
 * The banner overlay is suppressed while this app itself is in the
 * foreground AND either fullscreen mode is active or the explore tab is
 * showing: the explore map (fullscreen or not) already shows the nearest
 * station, so the floating banner would only cover it. On the records /
 * settings tabs, and in the background, the banner shows as before.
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
        isExploreTabVisible: Boolean = false,
    ): Boolean = isAppInForeground && (isFullscreen || isExploreTabVisible)
}

/** Foreground/fullscreen/tab state of this app, as last reported by the UI. */
data class AppDisplayState(
    val isAppInForeground: Boolean = false,
    val isFullscreen: Boolean = false,
    val isExploreTabVisible: Boolean = false,
) {
    val shouldSuppressBanner: Boolean
        get() = BannerSuppressionPolicy.shouldSuppressBanner(
            isAppInForeground,
            isFullscreen,
            isExploreTabVisible,
        )
}

/**
 * Hand-off point for the app's foreground + fullscreen + tab state.
 *
 * The UI side (app/home) owns the truth: it writes here whenever the
 * activity foreground state, the effective fullscreen state, or the
 * visible tab changes. The tracking side (overlay banner) only reads:
 * it gates new banners on [AppDisplayState.shouldSuppressBanner] and
 * dismisses an already-visible banner as soon as suppression turns on,
 * so entering the explore tab (or fullscreen) clears a banner that is
 * already showing. Neither side needs to know about the other's
 * internals.
 *
 * Writer contract for app/home:
 * - Call [setAppInForeground] from the activity lifecycle (true on
 *   start/resume, false on stop). Multi-window/bubble visibility counts
 *   as foreground while the activity is started.
 * - Call [setFullscreen] whenever the effective fullscreen state changes
 *   (manual toggle, multi-window auto entry/exit, back-press exit, tab
 *   switch exit). Report the effective state, not the raw toggle.
 * - Call [setExploreTabVisible] whenever the visible tab changes (true
 *   only while the explore tab is the current destination).
 * - On process start all default to false, so banners are never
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

    fun setExploreTabVisible(isExploreTabVisible: Boolean) {
        _state.update { it.copy(isExploreTabVisible = isExploreTabVisible) }
    }

    /** Updates the given fields atomically; null leaves a field unchanged. */
    fun update(
        isAppInForeground: Boolean? = null,
        isFullscreen: Boolean? = null,
        isExploreTabVisible: Boolean? = null,
    ) {
        _state.update { current ->
            current.copy(
                isAppInForeground = isAppInForeground ?: current.isAppInForeground,
                isFullscreen = isFullscreen ?: current.isFullscreen,
                isExploreTabVisible = isExploreTabVisible ?: current.isExploreTabVisible,
            )
        }
    }

    fun shouldSuppressBanner(): Boolean = _state.value.shouldSuppressBanner
}
