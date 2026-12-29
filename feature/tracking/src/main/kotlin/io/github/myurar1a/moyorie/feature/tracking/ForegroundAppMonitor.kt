package io.github.myurar1a.moyorie.feature.tracking

import android.app.AppOpsManager
import android.app.usage.UsageEvents
import android.app.usage.UsageStatsManager
import android.content.Context
import android.os.Process
import androidx.core.content.ContextCompat
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton

data class ForegroundEventSample(
    val packageName: String,
    val eventType: Int,
    val timestampMs: Long,
)

/**
 * Standard [UsageStatsManager] foreground app monitor (NO `QUERY_ALL_PACKAGES`).
 * Call [onScreenOff] on `ACTION_SCREEN_OFF` to immediately clear the cached
 * foreground package, and [onTrackingStopped] when a session ends so the next
 * session re-derives the foreground app from a full lookback.
 */
@Singleton
class ForegroundAppMonitor @Inject constructor(
    @ApplicationContext private val context: Context,
) {
    @Volatile
    private var lastKnownForegroundPackage: String? = null

    @Volatile
    private var lastQueriedAtMs: Long = 0L

    @Synchronized
    fun onScreenOff() {
        lastKnownForegroundPackage = null
        // The query watermark is deliberately kept: events after it include
        // the pause on screen-off and the resume on unlock, so the next query
        // stays incremental instead of rescanning the full lookback window.
    }

    @Synchronized
    fun onTrackingStopped() {
        lastKnownForegroundPackage = null
        // Force a full lookback next session: an app that stayed in the
        // foreground across the stop produces no new RESUMED event, so an
        // incremental query from the old watermark would miss it.
        lastQueriedAtMs = 0L
    }

    @Synchronized
    fun currentForegroundPackage(nowMs: Long = System.currentTimeMillis()): String? {
        if (!hasUsageStatsPermission()) {
            lastKnownForegroundPackage = null
            lastQueriedAtMs = 0L
            return null
        }
        val usageStatsManager = ContextCompat.getSystemService(context, UsageStatsManager::class.java)
            ?: return null

        val beginMs = if (lastQueriedAtMs > 0L) {
            (lastQueriedAtMs - OVERLAP_MS).coerceAtLeast(0L)
        } else {
            (nowMs - INITIAL_LOOKBACK_MS).coerceAtLeast(0L)
        }

        val samples = ArrayList<ForegroundEventSample>()
        val querySucceeded = try {
            val events = usageStatsManager.queryEvents(beginMs, nowMs)
            if (events != null) {
                val event = UsageEvents.Event()
                while (events.hasNextEvent()) {
                    events.getNextEvent(event)
                    if (event.eventType == UsageEvents.Event.ACTIVITY_RESUMED ||
                        event.eventType == UsageEvents.Event.ACTIVITY_PAUSED
                    ) {
                        val pkg = event.packageName ?: continue
                        samples.add(ForegroundEventSample(pkg, event.eventType, event.timeStamp))
                    }
                }
            }
            events != null
        } catch (_: Exception) {
            false
        }
        if (!querySucceeded) {
            // Do not advance the watermark past events we failed to read;
            // the next fix retries the same window.
            return lastKnownForegroundPackage
        }
        lastQueriedAtMs = nowMs
        lastKnownForegroundPackage = foldForegroundPackage(lastKnownForegroundPackage, samples)
        return lastKnownForegroundPackage
    }

    fun isTargetAppForeground(
        targetPackages: Set<String>,
        nowMs: Long = System.currentTimeMillis(),
    ): Boolean {
        if (targetPackages.isEmpty()) return false
        val fg = currentForegroundPackage(nowMs) ?: return false
        return fg in targetPackages
    }

    fun hasUsageStatsPermission(): Boolean {
        val appOps = ContextCompat.getSystemService(context, AppOpsManager::class.java) ?: return false
        val mode = appOps.unsafeCheckOpNoThrow(
            AppOpsManager.OPSTR_GET_USAGE_STATS,
            Process.myUid(),
            context.packageName,
        )
        return mode == AppOpsManager.MODE_ALLOWED
    }

    companion object {
        /**
         * First-query lookback. A target app may have been in the foreground
         * for hours before tracking starts; a short window contains no
         * RESUMED event for it and suppression would never engage. This scan
         * runs once per session (incremental afterwards), on the IO thread.
         */
        private const val INITIAL_LOOKBACK_MS = 24L * 60L * 60L * 1_000L
        private const val OVERLAP_MS = 1_000L

        internal fun foldForegroundPackage(
            previous: String?,
            events: List<ForegroundEventSample>,
        ): String? {
            var current = previous
            // Do not rely on queryEvents ordering guarantees.
            for (ev in events.sortedBy { it.timestampMs }) {
                when (ev.eventType) {
                    UsageEvents.Event.ACTIVITY_RESUMED -> current = ev.packageName
                    UsageEvents.Event.ACTIVITY_PAUSED -> if (current == ev.packageName) current = null
                }
            }
            return current
        }
    }
}
