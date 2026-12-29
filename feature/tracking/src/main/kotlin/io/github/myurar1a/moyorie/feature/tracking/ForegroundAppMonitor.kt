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
 * Call [onScreenOff] on `ACTION_SCREEN_OFF` to immediately clear the cached foreground package.
 */
@Singleton
class ForegroundAppMonitor @Inject constructor(
    @ApplicationContext private val context: Context,
) {
    @Volatile
    private var lastKnownForegroundPackage: String? = null

    @Volatile
    private var lastQueriedAtMs: Long = 0L

    fun onScreenOff() {
        lastKnownForegroundPackage = null
        lastQueriedAtMs = 0L
    }

    fun currentForegroundPackage(nowMs: Long = System.currentTimeMillis()): String? {
        if (!hasUsageStatsPermission()) {
            lastKnownForegroundPackage = null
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
        runCatching {
            val events = usageStatsManager.queryEvents(beginMs, nowMs) ?: return@runCatching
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
        private const val INITIAL_LOOKBACK_MS = 60_000L
        private const val OVERLAP_MS = 1_000L

        internal fun foldForegroundPackage(
            previous: String?,
            events: List<ForegroundEventSample>,
        ): String? {
            var current = previous
            for (ev in events) {
                when (ev.eventType) {
                    UsageEvents.Event.ACTIVITY_RESUMED -> current = ev.packageName
                    UsageEvents.Event.ACTIVITY_PAUSED -> if (current == ev.packageName) current = null
                }
            }
            return current
        }
    }
}
