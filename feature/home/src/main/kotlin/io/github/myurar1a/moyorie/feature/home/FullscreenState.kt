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
 * - Fullscreen continues across tab switches (UX round 3): leaving the
 *   explore tab does not clear either part. The caller hides the
 *   navigation suite and shows the thin bar + overlay menu on every tab.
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

    /**
     * Reconciles this state (rebuilt from a snapshot of the manual /
     * suppressed flags) with the *current* environment values, given the
     * environment observed on the previous composition.
     *
     * The caller must keep [previous] in saveable state: constructing a
     * fresh [FullscreenState] with the current environment and then
     * calling [onMultiWindowChanged] with that same value is a no-op, so
     * [autoSuppressed] would never reset and re-entering a split would
     * not auto-enter fullscreen again (the round-3 bug). Any environment
     * change resets the suppression; an unchanged environment (including
     * the very first composition, [previous] == null) keeps it.
     */
    fun reconciled(
        previous: FullscreenEnvironment?,
        current: FullscreenEnvironment,
    ): FullscreenState = copy(
        inMultiWindow = current.inMultiWindow,
        autoSetting = current.autoSetting,
        autoSuppressed = if (previous == null || previous == current) {
            autoSuppressed
        } else {
            false
        },
    )

    companion object {
        fun initial(inMultiWindow: Boolean, autoSetting: Boolean): FullscreenState =
            FullscreenState(inMultiWindow = inMultiWindow, autoSetting = autoSetting)
    }
}

/** Environment inputs to the fullscreen state machine, as last observed. */
data class FullscreenEnvironment(
    val inMultiWindow: Boolean,
    val autoSetting: Boolean,
)
