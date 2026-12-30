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

    /**
     * Index of [value] in [presets] (tolerance match), or null when the
     * saved value is off-step and must be shown as custom.
     */
    fun presetIndexOrNull(
        value: Float,
        presets: List<Float>,
        epsilon: Float = 0.001f,
    ): Int? = presets.indices.firstOrNull { abs(presets[it] - value) <= epsilon }

    /** Index of the step nearest to [value]; ties resolve to the lower step. */
    fun nearestPresetIndex(value: Float, presets: List<Float>): Int {
        require(presets.isNotEmpty()) { "presets must not be empty" }
        var best = 0
        var bestDistance = abs(presets[0] - value)
        for (index in 1 until presets.size) {
            val distance = abs(presets[index] - value)
            if (distance < bestDistance) {
                best = index
                bestDistance = distance
            }
        }
        return best
    }

    /**
     * Clamps a stepped range-slider pair so `0 <= start < end < count`.
     * The end thumb wins: an overlapping start is pulled one step below
     * it (and the end is pushed up only when it sits at index 0).
     */
    fun clampRangeIndices(start: Int, end: Int, count: Int): Pair<Int, Int> {
        require(count >= 2) { "a range needs at least two steps" }
        val clampedEnd = end.coerceIn(1, count - 1)
        val clampedStart = start.coerceIn(0, clampedEnd - 1)
        return clampedStart to clampedEnd
    }

    /**
     * Clamps a continuous (custom) range pair into [min]..[max] keeping
     * `start + minGap <= end`. The end wins, mirroring [clampRangeIndices].
     */
    fun clampCustomRange(
        start: Float,
        end: Float,
        min: Float,
        max: Float,
        minGap: Float,
    ): Pair<Float, Float> {
        val clampedEnd = end.coerceIn(min + minGap, max)
        val clampedStart = start.coerceIn(min, clampedEnd - minGap)
        return clampedStart to clampedEnd
    }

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
