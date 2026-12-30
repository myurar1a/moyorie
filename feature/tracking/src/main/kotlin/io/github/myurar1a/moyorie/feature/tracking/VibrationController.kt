package io.github.myurar1a.moyorie.feature.tracking

import android.content.Context
import android.os.VibrationAttributes
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import androidx.core.content.ContextCompat
import dagger.hilt.android.qualifiers.ApplicationContext
import io.github.myurar1a.moyorie.core.model.VibrationPattern
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Pure firing decision and waveform definition for notification vibration.
 *
 * Vibration is driven directly through the [Vibrator] instead of a
 * notification channel: channel vibration settings cannot be changed after
 * creation, and direct control keeps working when notifications are not
 * permitted or only the banner overlay is used. The notification-permission
 * state is therefore deliberately not an input here.
 */
object VibrationPolicy {

    /**
     * Whether a notification vibration should play. Suppression while a
     * target app is in the foreground silences vibration together with the
     * notification sound and TTS. An explicit test playback from the
     * settings screen ([isTestPlayback]) always plays (except
     * [VibrationPattern.NONE]) so the user can preview the selected pattern.
     */
    fun shouldVibrate(
        pattern: VibrationPattern,
        isSuppressedByForegroundApp: Boolean,
        isTestPlayback: Boolean = false,
    ): Boolean =
        pattern != VibrationPattern.NONE && (isTestPlayback || !isSuppressedByForegroundApp)

    /** Repeat-count bounds for [VibrationPattern.REPEAT]. */
    const val MIN_REPEAT_COUNT = 2
    const val MAX_REPEAT_COUNT = 5

    fun clampRepeatCount(count: Int): Int = count.coerceIn(MIN_REPEAT_COUNT, MAX_REPEAT_COUNT)

    /**
     * Waveform timings (alternating off/on milliseconds, starting with the
     * initial off delay) for [pattern], or null for [VibrationPattern.NONE].
     * [repeatCount] only applies to [VibrationPattern.REPEAT] (clamped to
     * [MIN_REPEAT_COUNT]..[MAX_REPEAT_COUNT]): that many 80ms pulses with
     * 120ms gaps, the same pulse/gap as [VibrationPattern.DOUBLE].
     */
    fun waveformTimings(
        pattern: VibrationPattern,
        repeatCount: Int = MIN_REPEAT_COUNT,
    ): LongArray? = when (pattern) {
        VibrationPattern.NONE -> null
        VibrationPattern.SHORT -> longArrayOf(0L, 80L)
        VibrationPattern.DOUBLE -> longArrayOf(0L, 80L, 120L, 80L)
        VibrationPattern.LONG -> longArrayOf(0L, 400L)
        VibrationPattern.TRIPLE -> longArrayOf(0L, 60L, 100L, 60L, 100L, 60L)
        VibrationPattern.REPEAT -> {
            val count = clampRepeatCount(repeatCount)
            LongArray(count * 2) { index ->
                when {
                    index == 0 -> 0L
                    index % 2 == 1 -> 80L
                    else -> 120L
                }
            }
        }
    }
}

/**
 * Plays [VibrationPattern]s via the platform [Vibrator].
 *
 * Uses [VibrationAttributes.USAGE_NOTIFICATION] so Do Not Disturb and
 * silent mode are honored by the platform instead of being bypassed.
 * Requires the normal (install-time) `VIBRATE` permission declared in the
 * feature/tracking manifest; no runtime request is needed.
 *
 * Settings test playback entry point: inject this singleton and call
 * [playTest] with the currently selected pattern. Unlike the TTS test it
 * does not need to route through [TrackingForegroundService] while
 * tracking, because there is no boot audio restriction to honor for
 * vibration; the direct call works identically whether tracking is
 * stopped, paused, or running, and never starts tracking as a side effect.
 */
@Singleton
class VibrationController @Inject constructor(
    @ApplicationContext private val context: Context,
) {

    /**
     * Vibrates for a nearest-station change / re-notify notification.
     * Returns true when a waveform was actually submitted.
     */
    fun vibrateForNotification(
        pattern: VibrationPattern,
        isSuppressedByForegroundApp: Boolean,
        repeatCount: Int = VibrationPolicy.MIN_REPEAT_COUNT,
    ): Boolean {
        if (!VibrationPolicy.shouldVibrate(pattern, isSuppressedByForegroundApp)) return false
        return play(pattern, repeatCount)
    }

    /** Settings-screen test playback of the selected [pattern]. */
    fun playTest(
        pattern: VibrationPattern,
        repeatCount: Int = VibrationPolicy.MIN_REPEAT_COUNT,
    ): Boolean {
        if (!VibrationPolicy.shouldVibrate(
                pattern = pattern,
                isSuppressedByForegroundApp = false,
                isTestPlayback = true,
            )
        ) {
            return false
        }
        return play(pattern, repeatCount)
    }

    private fun play(pattern: VibrationPattern, repeatCount: Int): Boolean {
        val timings = VibrationPolicy.waveformTimings(pattern, repeatCount) ?: return false
        return runCatching {
            val vibratorManager =
                ContextCompat.getSystemService(context, VibratorManager::class.java)
                    ?: return@runCatching false
            val vibrator = vibratorManager.defaultVibrator
            if (!vibrator.hasVibrator()) return@runCatching false
            val effect = if (vibrator.hasAmplitudeControl()) {
                val amplitudes = IntArray(timings.size) { index ->
                    // Timings alternate off/on starting with off.
                    if (index % 2 == 0) 0 else VibrationEffect.DEFAULT_AMPLITUDE
                }
                VibrationEffect.createWaveform(timings, amplitudes, -1)
            } else {
                VibrationEffect.createWaveform(timings, -1)
            }
            val attributes = VibrationAttributes.Builder()
                .setUsage(VibrationAttributes.USAGE_NOTIFICATION)
                .build()
            vibrator.vibrate(effect, attributes)
            true
        }.getOrDefault(false)
    }
}
