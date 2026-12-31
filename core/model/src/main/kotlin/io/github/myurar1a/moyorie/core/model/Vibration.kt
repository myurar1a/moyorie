package io.github.myurar1a.moyorie.core.model

import kotlinx.serialization.Serializable

/**
 * One vibration recipe: a base [pattern] repeated [repeatCount] times with
 * [repeatGapMs] between repetitions, all timings scaled by
 * [timeScalePercent]. [VibrationPattern.REPEAT] is a legacy value kept only
 * so old saved settings still decode; it is never produced by the UI and
 * [AppSettings.normalized] rewrites it to SHORT x count.
 */
/**
 * Amplitude-curve presets (UX round 4), selectable instead of a plain
 * [VibrationPattern]. Stored in the new [VibrationSpec.preset] field so
 * old app versions ignore it and play the mirrored fallback [pattern].
 */
@Serializable
enum class VibrationPreset {
    RISE,
    FALL,
    HEARTBEAT,
    WAVE,
    KNOCK,
    GENTLE,
    ;

    /** Pattern old versions (and no-amplitude devices) fall back to. */
    val fallbackPattern: VibrationPattern
        get() = when (this) {
            RISE, FALL, WAVE, GENTLE -> VibrationPattern.LONG
            HEARTBEAT, KNOCK -> VibrationPattern.DOUBLE
        }
}

@Serializable
data class VibrationSpec(
    val pattern: VibrationPattern = VibrationPattern.DOUBLE,
    val repeatCount: Int = 1,
    val repeatGapMs: Int = 300,
    /** Legacy duration scale percent (50 = half duration = faster). Mirrored from [speedMultiplierPercent]. */
    val timeScalePercent: Int = 100,
    /** Amplitude preset; null = plain [pattern]. New field (downgrade-safe). */
    val preset: VibrationPreset? = null,
    /**
     * Speed multiplier percent (50..200; larger = faster, UX round 4).
     * Null in old settings: derived from legacy [timeScalePercent] as
     * 10000/timeScale, and mirrored back for downgrade compatibility.
     */
    val speedMultiplierPercent: Int? = null,
) {
    /** Resolved speed multiplier percent (50..200, larger = faster). */
    fun speedPercent(): Int = (speedMultiplierPercent
        ?: (10_000 / timeScalePercent.coerceIn(50, 200))).coerceIn(50, 200)

    fun sanitized(): VibrationSpec {
        val speed = speedPercent()
        return copy(
            // Mirror the preset fallback into pattern so old versions
            // (which ignore [preset]) still vibrate a similar shape.
            pattern = preset?.fallbackPattern
                ?: if (pattern == VibrationPattern.REPEAT) VibrationPattern.SHORT else pattern,
            repeatCount = repeatCount.coerceIn(1, 5),
            repeatGapMs = repeatGapMs.coerceIn(100, 1000),
            speedMultiplierPercent = speed,
            timeScalePercent = (10_000 / speed).coerceIn(50, 200),
        )
    }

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
     * One preset cycle as (durationMs, amplitude 1..255) segments;
     * amplitude 0 = silence. Segment durations are pre-speed-scale.
     */
    fun presetSegments(preset: VibrationPreset): List<Pair<Long, Int>> = when (preset) {
        VibrationPreset.RISE -> listOf(
            60L to 40, 60L to 90, 60L to 150, 60L to 210, 120L to 255,
        )
        VibrationPreset.FALL -> listOf(
            120L to 255, 60L to 210, 60L to 150, 60L to 90, 60L to 40,
        )
        VibrationPreset.HEARTBEAT -> listOf(
            90L to 255, 110L to 0, 70L to 170, 320L to 0,
            90L to 255, 110L to 0, 70L to 170,
        )
        VibrationPreset.WAVE -> listOf(
            70L to 60, 70L to 160, 70L to 255, 70L to 160,
            70L to 60, 70L to 160, 70L to 255, 70L to 160, 70L to 60,
        )
        VibrationPreset.KNOCK -> listOf(
            60L to 255, 90L to 0, 60L to 255, 90L to 0, 110L to 255,
        )
        VibrationPreset.GENTLE -> listOf(
            90L to 50, 90L to 80, 140L to 110, 90L to 80, 90L to 50,
        )
    }

    /**
     * Full waveform for [spec]: base pattern (or preset segments) scaled
     * by the speed multiplier (larger = shorter), repeated repeatCount
     * times separated by repeatGapMs of silence. Returns null when
     * nothing should vibrate. Total duration is clamped to
     * [MAX_TOTAL_MS] by dropping trailing repetitions.
     */
    fun timings(spec: VibrationSpec): LongArray? {
        val s = spec.sanitized()
        if (s.preset == null && s.pattern == VibrationPattern.NONE) return null
        val base = if (s.preset != null) {
            longArrayOf(0L, *presetSegments(s.preset).map { it.first }.toLongArray())
        } else {
            baseTimings(s.pattern)
        }
        // Duration scale is the inverse of the speed multiplier.
        val scaled = LongArray(base.size) { i ->
            if (i == 0) 0L else (base[i] * 100 / s.speedPercent()).coerceAtLeast(1L)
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

    /**
     * Amplitudes parallel to [timings] for [spec]: preset segments carry
     * their curve (repeated with the same gap structure); plain patterns
     * use [defaultAmplitude] for on-segments. Devices without amplitude
     * control ignore this and play the timing shape only.
     */
    fun amplitudes(spec: VibrationSpec, defaultAmplitude: Int = 255): IntArray? {
        val timings = timings(spec) ?: return null
        val s = spec.sanitized()
        val out = IntArray(timings.size)
        if (s.preset == null) {
            for (i in timings.indices) {
                out[i] = if (i % 2 == 1) defaultAmplitude else 0
            }
            return out
        }
        val segments = presetSegments(s.preset)
        var index = 1
        repeat(s.repeatCount) { rep ->
            if (rep > 0) {
                if (index >= timings.size) return out
                out[index++] = 0 // repeat gap
            }
            for ((_, amplitude) in segments) {
                if (index >= timings.size) return out
                out[index++] = amplitude
            }
        }
        return out
    }

    /**
     * Spec to actually play: without amplitude control a preset's curve
     * (including its silent segments) cannot be expressed, so fall back
     * to the preset's plain fallback pattern shape.
     */
    fun effectiveSpec(spec: VibrationSpec, hasAmplitudeControl: Boolean): VibrationSpec {
        val s = spec.sanitized()
        return if (s.preset != null && !hasAmplitudeControl) {
            s.copy(preset = null, pattern = s.preset.fallbackPattern)
        } else {
            s
        }
    }

    fun totalDurationMs(timings: LongArray): Long = timings.sum()
}
