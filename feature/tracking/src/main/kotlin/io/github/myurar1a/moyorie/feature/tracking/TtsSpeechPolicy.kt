package io.github.myurar1a.moyorie.feature.tracking

import io.github.myurar1a.moyorie.core.engine.SimpleApproxDistanceCalculator
import io.github.myurar1a.moyorie.core.location.LocationFix
import io.github.myurar1a.moyorie.core.model.AppSettings
import io.github.myurar1a.moyorie.core.model.TtsTargetFilter
import kotlin.math.roundToInt

/**
 * Pure TTS decision & formatting policy strictly following docs/03 §2.
 */
object TtsSpeechPolicy {
    fun shouldSpeakNearestStation(
        settings: AppSettings,
        isAccessed: Boolean,
        isAudioHardeningRestricted: Boolean,
        isSuppressedByForegroundApp: Boolean,
    ): Boolean {
        if (!settings.ttsEnabled || isAudioHardeningRestricted || isSuppressedByForegroundApp) return false
        return when (settings.ttsTargetFilter) {
            TtsTargetFilter.ALL -> true
            TtsTargetFilter.UNACCESSED_ONLY -> !isAccessed
            TtsTargetFilter.TARGET_ONLY -> false
        }
    }

    fun shouldSpeakTargetAlert(
        settings: AppSettings,
        isAudioHardeningRestricted: Boolean,
        isSuppressedByForegroundApp: Boolean,
    ): Boolean {
        if (!settings.ttsEnabled || isAudioHardeningRestricted || isSuppressedByForegroundApp) return false
        return settings.ttsAlwaysReadTargetAlert || settings.ttsTargetFilter == TtsTargetFilter.TARGET_ONLY
    }

    fun formatStationUtterance(
        stationName: String,
        stationKana: String,
        preferKana: Boolean,
        isTargetAlert: Boolean,
        distanceMeters: Double,
    ): String {
        val label = if (preferKana && stationKana.isNotBlank()) stationKana else stationName
        val distText = if (distanceMeters >= 1_000.0) {
            String.format("%.1fキロ", distanceMeters / 1_000.0)
        } else {
            "${distanceMeters.roundToInt()}メートル"
        }
        return if (isTargetAlert) {
            "指定駅、${label}、までおよそ${distText}です"
        } else {
            "最寄り駅、${label}、${distText}"
        }
    }
}

/**
 * Resolves the effective minimum interval for `track_points` recording.
 *
 * When `trackLogSyncIntervalWithLocation` is ON, the recording interval is
 * unified with the location interval (`minIntervalMs`): every fix that
 * also passes the distance/accuracy filters can be recorded, and changing
 * the location interval changes the recording density with it. When OFF,
 * the dedicated `trackLogMinIntervalMs` applies as before. Only the
 * interval is unified; the minimum distance and accuracy filters keep
 * their own settings in both modes.
 */
object TrackLogIntervalPolicy {
    fun effectiveMinIntervalMs(settings: AppSettings): Long =
        if (settings.trackLogSyncIntervalWithLocation) {
            settings.minIntervalMs
        } else {
            settings.trackLogMinIntervalMs
        }.coerceAtLeast(0L)
}

/**
 * Independent recording filter for `track_points` so nearest-station judgment (which allows warps
 * by default) stays completely decoupled from GPS track logging.
 */
class TrackLogFilter {
    private var lastRecordedFix: LocationFix? = null

    fun shouldRecord(fix: LocationFix, settings: AppSettings): Boolean {
        if (!settings.trackLogEnabled) return false
        if (fix.accuracyMeters > settings.trackLogAccuracyFilterMeters) return false
        val prev = lastRecordedFix
        if (prev == null) {
            lastRecordedFix = fix
            return true
        }
        val dtMs = fix.timeMs - prev.timeMs
        val distM = SimpleApproxDistanceCalculator.distanceMeters(prev.lat, prev.lng, fix.lat, fix.lng)
        val effectiveMinIntervalMs = TrackLogIntervalPolicy.effectiveMinIntervalMs(settings)
        return if (dtMs >= effectiveMinIntervalMs && distM >= settings.trackLogMinDistanceMeters) {
            lastRecordedFix = fix
            true
        } else {
            false
        }
    }

    fun reset() {
        lastRecordedFix = null
    }
}
