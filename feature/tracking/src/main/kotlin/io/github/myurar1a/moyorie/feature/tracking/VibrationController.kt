package io.github.myurar1a.moyorie.feature.tracking

import android.content.Context
import android.os.SystemClock
import android.os.VibrationAttributes
import android.os.VibrationEffect
import android.os.VibratorManager
import androidx.core.content.ContextCompat
import dagger.hilt.android.qualifiers.ApplicationContext
import io.github.myurar1a.moyorie.core.model.AppSettings
import io.github.myurar1a.moyorie.core.model.NewStationClassifier
import io.github.myurar1a.moyorie.core.model.NewStationEvent
import io.github.myurar1a.moyorie.core.model.NewStationState
import io.github.myurar1a.moyorie.core.model.VibrationEvent
import io.github.myurar1a.moyorie.core.model.VibrationPattern
import io.github.myurar1a.moyorie.core.model.VibrationSpec
import io.github.myurar1a.moyorie.core.model.VibrationWaveform
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Pure firing decision for event-specific vibration (UX round 3).
 *
 * Vibration is driven directly through the [android.os.Vibrator] instead of
 * a notification channel: channel vibration settings cannot be changed
 * after creation, and direct control keeps working when notifications are
 * not permitted or only the banner overlay is used. The
 * notification-permission state is therefore deliberately not an input.
 *
 * Suppression while a target app is in the foreground silences every
 * event, including RED_NEW (no bypass), together with the notification
 * sound and TTS. The master switch ([AppSettings.vibrationEnabled]) also
 * silences every event. An explicit test playback from the settings
 * screen bypasses both so the user can preview a spec; a NONE pattern
 * never plays.
 */
object VibrationPlaybackPolicy {

    fun shouldVibrate(
        settings: AppSettings,
        event: VibrationEvent,
        isSuppressedByForegroundApp: Boolean,
    ): Boolean = shouldVibrate(
        spec = settings.vibrationSpecFor(event),
        masterEnabled = settings.vibrationEnabled,
        isSuppressedByForegroundApp = isSuppressedByForegroundApp,
    )

    fun shouldVibrate(
        spec: VibrationSpec,
        masterEnabled: Boolean,
        isSuppressedByForegroundApp: Boolean,
        isTestPlayback: Boolean = false,
    ): Boolean {
        if (spec.sanitized().pattern == VibrationPattern.NONE) return false
        if (isTestPlayback) return true
        return masterEnabled && !isSuppressedByForegroundApp
    }
}

/**
 * Priority arbitration between overlapping waveforms. No queueing: while a
 * waveform is playing, an equal- or lower-priority event is dropped and a
 * higher-priority event interrupts (the platform vibrator replaces the
 * current effect). Once the playing waveform's end time has passed, any
 * event may play.
 *
 * Pure and clock-injected so tests can drive it deterministically; the
 * controller feeds it [SystemClock.elapsedRealtime].
 */
class VibrationArbiter {
    private var playingPriority: Int = Int.MAX_VALUE
    private var playingUntilMs: Long = Long.MIN_VALUE

    /**
     * Decides whether [event] may start at [nowMs] with a waveform of
     * [durationMs]. Records the waveform as playing when it may.
     */
    @Synchronized
    fun tryAcquire(event: VibrationEvent, nowMs: Long, durationMs: Long): Boolean =
        tryAcquirePriority(event.priority, nowMs, durationMs)

    /** Priority-level acquire; test playback uses the lowest priority. */
    @Synchronized
    fun tryAcquirePriority(priority: Int, nowMs: Long, durationMs: Long): Boolean {
        val stillPlaying = nowMs < playingUntilMs
        if (stillPlaying && priority >= playingPriority) return false
        playingPriority = priority
        playingUntilMs = nowMs + durationMs.coerceAtLeast(0L)
        return true
    }

    @Synchronized
    fun reset() {
        playingPriority = Int.MAX_VALUE
        playingUntilMs = Long.MIN_VALUE
    }
}

/**
 * Picks the single vibration event for one fix / timer firing. When
 * several events fire together only the highest-priority one plays
 * (TARGET_APPROACH > RED_NEW > YELLOW_NEW > TODAY_NEW > NEAREST_CHANGE >
 * RE_NOTIFY); the rest are dropped, not queued.
 */
object VibrationEventSelector {

    fun highestPriority(events: Collection<VibrationEvent>): VibrationEvent? =
        events.minByOrNull { it.priority }

    /**
     * Event for a fix commit.
     *
     * - [targetAlertFired]: a target-station approach edge fired.
     * - [stationNotificationFired]: the nearest-station notification passed
     *   the per-station cooldown. Nearest-change and new-station detection
     *   vibration ride on this gate so nearest-station flip-flop inside the
     *   cooldown cannot spam vibration. Detection itself is independent of
     *   auto-recording and the accuracy filter: the caller classifies from
     *   the pre-record access facts either way.
     * - [stationChanged]: the nearest station differs from the previous fix.
     * - [newStationEvent]: deduplicated detection result for this station
     *   (see [NewStationDetectionTracker]); only consulted when the station
     *   notification fired. On a same-station cooldown re-fire this is how
     *   a month/day boundary crossed while staying surfaces as
     *   YELLOW_NEW / TODAY_NEW instead of RE_NOTIFY.
     *
     * A same-station cooldown re-fire without a new-station detection is
     * classified as [VibrationEvent.RE_NOTIFY], same as the re-notify
     * timer.
     */
    fun forFix(
        targetAlertFired: Boolean,
        stationNotificationFired: Boolean,
        stationChanged: Boolean,
        newStationEvent: NewStationEvent?,
    ): VibrationEvent? {
        val candidates = ArrayList<VibrationEvent>(3)
        if (targetAlertFired) candidates += VibrationEvent.TARGET_APPROACH
        if (stationNotificationFired) {
            newStationEvent?.toVibrationEvent()?.let { candidates += it }
            candidates += if (stationChanged) {
                VibrationEvent.NEAREST_CHANGE
            } else {
                VibrationEvent.RE_NOTIFY
            }
        }
        return highestPriority(candidates)
    }

    /**
     * Event for a re-notify timer firing. The caller re-classifies the
     * station at fire time, so staying across a month/day boundary
     * surfaces as YELLOW_NEW / TODAY_NEW (once per stay and period, via
     * [NewStationDetectionTracker]); otherwise it is RE_NOTIFY.
     */
    fun forReNotifyTimer(newStationEvent: NewStationEvent?): VibrationEvent =
        newStationEvent?.toVibrationEvent() ?: VibrationEvent.RE_NOTIFY

    fun NewStationEvent.toVibrationEvent(): VibrationEvent? = when (this) {
        NewStationEvent.RED -> VibrationEvent.RED_NEW
        NewStationEvent.YELLOW -> VibrationEvent.YELLOW_NEW
        NewStationEvent.TODAY -> VibrationEvent.TODAY_NEW
        NewStationEvent.NONE -> null
    }
}

/**
 * Deduplicates new-station detection vibration within one stay at a
 * station. Detection is not recording: with auto-record OFF (or an
 * accuracy-filtered fix) the station stays a candidate, so without this
 * guard every re-notify / cooldown re-fire would replay RED/YELLOW/TODAY
 * instead of RE_NOTIFY.
 *
 * A detection is consumed at most once per (station, state, period):
 * RED once per stay, YELLOW once per calendar month, TODAY once per day
 * (Asia/Tokyo, via [NewStationClassifier]). Leaving to another nearest
 * station ([onNearestStationChanged]) resets the guard, so a later
 * re-approach can detect again. Consuming happens even when playback is
 * suppressed / master-off / outranked by a simultaneous higher-priority
 * event: the detection happened and is not replayed later in the stay.
 */
class NewStationDetectionTracker {
    private var lastConsumedKey: String? = null

    /** Call when the nearest station changes; clears the per-stay guard. */
    @Synchronized
    fun onNearestStationChanged() {
        lastConsumedKey = null
    }

    @Synchronized
    fun reset() {
        lastConsumedKey = null
    }

    /**
     * Returns the detection event for [state] if it has not been consumed
     * yet for this stay/period, consuming it; otherwise null.
     */
    @Synchronized
    fun consume(stationId: String, state: NewStationState, nowMs: Long): NewStationEvent? {
        val event = NewStationClassifier.eventFor(state)
        if (event == NewStationEvent.NONE) return null
        val period = when (state) {
            NewStationState.RED_CANDIDATE -> "red"
            NewStationState.YELLOW_CANDIDATE -> NewStationClassifier.yearMonthKey(nowMs)
            NewStationState.TODAY_CANDIDATE -> NewStationClassifier.todayKey(nowMs).toString()
            NewStationState.ACCESSED_TODAY,
            NewStationState.ACCESSED_UNKNOWN_DATE -> return null
        }
        val key = "$stationId|${state.name}|$period"
        if (key == lastConsumedKey) return null
        lastConsumedKey = key
        return event
    }
}

/**
 * Plays event-specific [VibrationSpec]s via the platform vibrator.
 *
 * Uses [VibrationAttributes.USAGE_NOTIFICATION] so Do Not Disturb and
 * silent mode are honored by the platform instead of being bypassed, for
 * every event including RED_NEW. Requires the normal (install-time)
 * `VIBRATE` permission declared in the feature/tracking manifest; no
 * runtime request is needed.
 *
 * Settings test playback entry point: inject this singleton and call
 * [playTest] with the spec being edited. Unlike the TTS test it does not
 * need to route through [TrackingForegroundService], because there is no
 * boot audio restriction to honor for vibration; the direct call works
 * identically whether tracking is stopped, paused, or running, and never
 * starts tracking as a side effect. Manual station recording never calls
 * this controller, so it never vibrates.
 */
@Singleton
class VibrationController @Inject constructor(
    @ApplicationContext private val context: Context,
) {
    private val arbiter = VibrationArbiter()

    /**
     * Vibrates for [event], resolving its spec from [settings] (event
     * override or inherited common). Returns true when a waveform was
     * actually submitted; false when the master switch is off, the event
     * is suppressed, the spec is NONE, or arbitration dropped it.
     */
    fun vibrate(
        event: VibrationEvent,
        settings: AppSettings,
        isSuppressedByForegroundApp: Boolean,
    ): Boolean {
        if (!VibrationPlaybackPolicy.shouldVibrate(settings, event, isSuppressedByForegroundApp)) {
            return false
        }
        val spec = settings.vibrationSpecFor(event)
        val timings = VibrationWaveform.timings(spec) ?: return false
        val nowMs = SystemClock.elapsedRealtime()
        if (!arbiter.tryAcquire(event, nowMs, VibrationWaveform.totalDurationMs(timings))) {
            return false
        }
        return play(spec)
    }

    /**
     * Settings-screen test playback of [spec]. Bypasses the master switch
     * and foreground-app suppression (explicit user preview) but still
     * respects NONE. Recorded at the lowest arbitration priority so a real
     * event can interrupt the preview, never the other way round.
     */
    fun playTest(spec: VibrationSpec): Boolean {
        if (!VibrationPlaybackPolicy.shouldVibrate(
                spec = spec,
                masterEnabled = false,
                isSuppressedByForegroundApp = true,
                isTestPlayback = true,
            )
        ) {
            return false
        }
        val timings = VibrationWaveform.timings(spec) ?: return false
        // Force-acquire at lowest priority: reset first so a playing event
        // waveform does not block the explicit preview.
        arbiter.reset()
        arbiter.tryAcquirePriority(
            Int.MAX_VALUE,
            SystemClock.elapsedRealtime(),
            VibrationWaveform.totalDurationMs(timings),
        )
        return play(spec)
    }

    /** Stops any playing waveform and clears arbitration (pause/stop). */
    fun cancel() {
        arbiter.reset()
        runCatching {
            ContextCompat.getSystemService(context, VibratorManager::class.java)
                ?.defaultVibrator?.cancel()
        }
    }

    private fun play(spec: VibrationSpec): Boolean = runCatching {
        val vibratorManager =
            ContextCompat.getSystemService(context, VibratorManager::class.java)
                ?: return@runCatching false
        val vibrator = vibratorManager.defaultVibrator
        if (!vibrator.hasVibrator()) return@runCatching false
        // Presets need amplitude control for their curve; without it the
        // fallback pattern shape plays instead.
        val effective = VibrationWaveform.effectiveSpec(spec, vibrator.hasAmplitudeControl())
        val timings = VibrationWaveform.timings(effective) ?: return@runCatching false
        val effect = if (vibrator.hasAmplitudeControl()) {
            val amplitudes = VibrationWaveform.amplitudes(
                effective,
                VibrationEffect.DEFAULT_AMPLITUDE,
            ) ?: return@runCatching false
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
