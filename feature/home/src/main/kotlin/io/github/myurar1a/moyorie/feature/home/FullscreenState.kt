package io.github.myurar1a.moyorie.feature.home

/**
 * Explore fullscreen state machine (design §4.4), pure and unit-tested.
 *
 * `effective = manual || (inMultiWindow && autoSetting && !autoSuppressed)`
 *
 * - Manual entry/exit is explicit (rail button, layer sheet, menu, back).
 * - Exiting while multi-window auto-fullscreen would immediately re-enter
 *   sets [autoSuppressed] for the rest of that multi-window session.
 * - [autoSuppressed] resets whenever multi-window is entered or left, and
 *   when the auto setting toggles, so a fresh split session auto-enters.
 * - Leaving the explore tab clears only the manual part; the auto part is
 *   gated by the caller to the explore tab.
 * - Nothing here is persisted: process restart starts from [initial].
 */
data class FullscreenState(
    val manual: Boolean = false,
    val autoSuppressed: Boolean = false,
    val inMultiWindow: Boolean = false,
    val autoSetting: Boolean = true,
) {
    val effective: Boolean
        get() = manual || (inMultiWindow && autoSetting && !autoSuppressed)

    /** True when fullscreen is on only because of multi-window auto entry. */
    val isAutoOnly: Boolean get() = effective && !manual

    fun enterManual(): FullscreenState = copy(manual = true, autoSuppressed = false)

    /**
     * Menu "解除" / back press. Clears manual and, if auto would instantly
     * re-enter, suppresses it for this multi-window session.
     */
    fun exitRequested(): FullscreenState = copy(
        manual = false,
        autoSuppressed = autoSuppressed || (inMultiWindow && autoSetting),
    )

    fun onMultiWindowChanged(inMultiWindow: Boolean): FullscreenState =
        if (inMultiWindow == this.inMultiWindow) {
            this
        } else {
            copy(inMultiWindow = inMultiWindow, autoSuppressed = false)
        }

    fun onAutoSettingChanged(autoSetting: Boolean): FullscreenState =
        if (autoSetting == this.autoSetting) {
            this
        } else {
            copy(autoSetting = autoSetting, autoSuppressed = false)
        }

    /** Tab switch / navigating to records or settings from the menu. */
    fun onLeaveExploreTab(): FullscreenState = copy(manual = false)

    companion object {
        fun initial(inMultiWindow: Boolean, autoSetting: Boolean): FullscreenState =
            FullscreenState(inMultiWindow = inMultiWindow, autoSetting = autoSetting)
    }
}
