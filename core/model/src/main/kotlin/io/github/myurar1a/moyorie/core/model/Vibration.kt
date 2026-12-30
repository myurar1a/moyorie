package io.github.myurar1a.moyorie.core.model

import kotlinx.serialization.Serializable

/**
 * One vibration recipe: a base [pattern] repeated [repeatCount] times with
 * [repeatGapMs] between repetitions, all timings scaled by
 * [timeScalePercent]. [VibrationPattern.REPEAT] is a legacy value kept only
 * so old saved settings still decode; it is never produced by the UI and
 * [AppSettings.normalized] rewrites it to SHORT x count.
 */
@Serializable
data class VibrationSpec(
    val pattern: VibrationPattern = VibrationPattern.DOUBLE,
    val repeatCount: Int = 1,
    val repeatGapMs: Int = 300,
    val timeScalePercent: Int = 100,
) {
    fun sanitized(): VibrationSpec = copy(
        pattern = if (pattern == VibrationPattern.REPEAT) VibrationPattern.SHORT else pattern,
        repeatCount = repeatCount.coerceIn(1, 5),
        repeatGapMs = repeatGapMs.coerceIn(100, 1000),
        timeScalePercent = timeScalePercent.coerceIn(50, 200),
    )

    companion object {
        val COMMON_DEFAULT = VibrationSpec(VibrationPattern.DOUBLE, 1)
        val TARGET_APPROACH_DEFAULT = VibrationSpec(VibrationPattern.TRIPLE, 1)
        val RED_NEW_DEFAULT = VibrationSpec(VibrationPattern.LONG, 2)
        val YELLOW_NEW_DEFAULT = VibrationSpec(VibrationPattern.DOUBLE, 2)
        val RE_NOTIFY_DEFAULT = VibrationSpec(VibrationPattern.SHORT, 1)
    }
}

/**
 * Vibration events in firing priority order (lower [priority] wins when
 * several fire for the same fix; only one waveform plays).
 */
enum class VibrationEvent(val priority: Int) {
    TARGET_APPROACH(0),
    RED_NEW(1),
    YELLOW_NEW(2),
    TODAY_NEW(3),
    NEAREST_CHANGE(4),
    RE_NOTIFY(5),
}

/** Pure waveform generation shared by the tracking service and tests. */
object VibrationWaveform {
    const val MAX_TOTAL_MS = 6_000L

    /** Base (on, off, on, ...) timings starting with an initial delay of 0. */
    fun baseTimings(pattern: VibrationPattern): LongArray = when (pattern) {
        VibrationPattern.NONE -> longArrayOf(0)
        VibrationPattern.SHORT, VibrationPattern.REPEAT -> longArrayOf(0, 80)
        VibrationPattern.DOUBLE -> longArrayOf(0, 80, 120, 80)
        VibrationPattern.LONG -> longArrayOf(0, 400)
        VibrationPattern.TRIPLE -> longArrayOf(0, 60, 100, 60, 100, 60)
    }

    /**
     * Full waveform for [spec]: base pattern scaled by timeScalePercent,
     * repeated repeatCount times separated by repeatGapMs of silence.
     * Returns null when nothing should vibrate. Total duration is clamped
     * to [MAX_TOTAL_MS] by dropping trailing repetitions.
     */
    fun timings(spec: VibrationSpec): LongArray? {
        val s = spec.sanitized()
        if (s.pattern == VibrationPattern.NONE) return null
        val base = baseTimings(s.pattern)
        val scaled = LongArray(base.size) { i ->
            if (i == 0) 0L else (base[i] * s.timeScalePercent / 100).coerceAtLeast(1L)
        }
        val out = ArrayList<Long>()
        var total = 0L
        repeat(s.repeatCount) { rep ->
            if (rep > 0) {
                if (total + s.repeatGapMs > MAX_TOTAL_MS) return@repeat
                out.add(s.repeatGapMs.toLong())
                total += s.repeatGapMs
            }
            for (i in 1 until scaled.size) {
                if (total + scaled[i] > MAX_TOTAL_MS) break
                out.add(scaled[i])
                total += scaled[i]
            }
        }
        if (out.isEmpty()) return null
        return longArrayOf(0L, *out.toLongArray())
    }

    fun totalDurationMs(timings: LongArray): Long = timings.sum()
}
