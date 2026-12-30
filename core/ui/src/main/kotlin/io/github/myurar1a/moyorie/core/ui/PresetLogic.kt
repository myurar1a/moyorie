package io.github.myurar1a.moyorie.core.ui

import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.math.roundToLong

/**
 * Pure preset-derivation logic for preset+custom numeric fields.
 *
 * The selected preset is never stored: it is derived from the current
 * value, so a restored value that matches no preset simply shows as
 * "カスタム" and is never destroyed by opening the settings screen.
 */
object PresetLogic {

    /** Exact-match derivation for integral presets. */
    fun <T> isPresetValue(value: T, presets: List<T>): Boolean = value in presets

    /** Tolerance-match derivation for float presets (slider arithmetic). */
    fun isPresetFloat(value: Float, presets: List<Float>, epsilon: Float = 0.001f): Boolean =
        presets.any { abs(it - value) <= epsilon }

    fun isPresetDouble(value: Double, presets: List<Double>, epsilon: Double = 0.001): Boolean =
        presets.any { abs(it - value) <= epsilon }

    /** Snaps a slider value to [step] and clamps it into [min]..[max]. */
    fun snapToStep(value: Float, step: Float, min: Float, max: Float): Float {
        if (step <= 0f) return value.coerceIn(min, max)
        val snapped = (value / step).roundToInt() * step
        return snapped.coerceIn(min, max)
    }
}

/** Display formatting for setting values (pure, unit-testable). */
object SettingsValueFormat {

    /**
     * Location interval in seconds, never ms: 200 -> "0.2秒",
     * 3_000 -> "3秒", 90_000 -> "1分30秒", 300_000 -> "5分".
     */
    fun formatIntervalMs(ms: Long): String {
        if (ms < 60_000L) {
            val seconds = ms / 1000.0
            return if (ms % 1000L == 0L) {
                "${ms / 1000}秒"
            } else {
                // Trim trailing zeros: 0.20 -> 0.2, 1.50 -> 1.5.
                val text = "%.2f".format(seconds).trimEnd('0').trimEnd('.')
                "${text}秒"
            }
        }
        val minutes = ms / 60_000L
        val restSeconds = (ms % 60_000L) / 1000L
        return if (restSeconds == 0L) "${minutes}分" else "${minutes}分${restSeconds}秒"
    }

    /** Parses a seconds input ("0.5", "3", "90") into ms, or null. */
    fun parseIntervalSecondsInput(raw: String): Long? {
        val seconds = raw.trim().toDoubleOrNull() ?: return null
        if (seconds.isNaN() || seconds.isInfinite()) return null
        return (seconds * 1000.0).roundToLong()
    }

    fun formatMeters(meters: Float): String =
        if (meters == meters.toInt().toFloat()) "${meters.toInt()} m" else "${"%.1f".format(meters)} m"

    fun formatPercent(ratio: Float): String = "${(ratio * 100).roundToInt()}%"
}
