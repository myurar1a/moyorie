package io.github.myurar1a.moyorie.feature.tracking

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import io.github.myurar1a.moyorie.core.model.NearbyStation
import io.github.myurar1a.moyorie.core.model.NewStationClassifier
import io.github.myurar1a.moyorie.core.model.NewStationState
import io.github.myurar1a.moyorie.core.model.TrackingState
import kotlin.math.roundToInt

/**
 * Separated notification channels & builders per docs/04 §3.
 */
object TrackingNotifications {
    const val CHANNEL_ONGOING = "ch_tracking_ongoing"
    const val CHANNEL_UNACCESSED = "ch_station_unaccessed"
    const val CHANNEL_ACCESSED = "ch_station_accessed"
    const val CHANNEL_TARGET_ALERT = "ch_target_alert"
    const val CHANNEL_SYSTEM_ALERTS = "ch_system_alerts"

    const val NOTIFICATION_ID_ONGOING = 1001
    const val NOTIFICATION_ID_STATION = 1002
    const val NOTIFICATION_ID_TARGET = 1003
    const val NOTIFICATION_ID_SYSTEM = 1004

    fun ensureChannels(context: Context) {
        val nm = ContextCompat.getSystemService(context, NotificationManager::class.java) ?: return
        val channels = listOf(
            NotificationChannel(
                CHANNEL_ONGOING,
                "測位中ステータス",
                NotificationManager.IMPORTANCE_LOW,
            ).apply {
                description = "moyorie の常駐測位ステータスを表示します"
                setShowBadge(false)
            },
            NotificationChannel(
                CHANNEL_UNACCESSED,
                "未アクセス駅通知",
                NotificationManager.IMPORTANCE_DEFAULT,
            ).apply {
                description = "未アクセスの最寄り駅に到達した際に通知します"
            },
            NotificationChannel(
                CHANNEL_ACCESSED,
                "アクセス済み駅通知",
                NotificationManager.IMPORTANCE_LOW,
            ).apply {
                description = "アクセス済みの最寄り駅に到達した際に通知します"
            },
            NotificationChannel(
                CHANNEL_TARGET_ALERT,
                "指定駅接近アラート",
                NotificationManager.IMPORTANCE_HIGH,
            ).apply {
                description = "登録した指定駅の通知半径へ進入した際に通知します"
            },
            NotificationChannel(
                CHANNEL_SYSTEM_ALERTS,
                "システム・権限お知らせ",
                NotificationManager.IMPORTANCE_DEFAULT,
            ).apply {
                description = "権限不足や自動再開エラーなどの重要なお知らせ"
            },
        )
        nm.createNotificationChannels(channels)
    }

    fun buildOngoingNotification(
        context: Context,
        state: TrackingState,
        nearest: NearbyStation?,
        isAudioHardeningRestricted: Boolean,
        errorMessage: String? = null,
        // Latest classification of [nearest] (赤新/黄新/今日新/済 badge);
        // null when unknown (e.g. restored snapshot before the first fix).
        newStationState: NewStationState? = null,
    ): Notification {
        val title = when (state) {
            TrackingState.Running -> nearest?.let {
                val badge = newStationState?.let(NewStationClassifier::badgeLabel)
                if (badge != null) "最寄り: ${it.station.name}（$badge）" else "最寄り: ${it.station.name}"
            } ?: "測位中..."
            TrackingState.Paused -> "一時停止中"
            TrackingState.Stopped -> "停止中"
        }
        val text = when (state) {
            // A dead location stream must be visible on the ongoing
            // notification, not only in UI state.
            TrackingState.Running -> errorMessage ?: nearest?.let {
                val dist = formatDistance(it.displayDistanceMeters)
                val suffix = if (isAudioHardeningRestricted) "（音声制限中）" else ""
                "${it.station.primaryLineName} / $dist$suffix"
            } ?: "現在地を取得しています"
            TrackingState.Paused -> "測位を一時停止しています（再開または終了を選択）"
            TrackingState.Stopped -> "測位を停止しました"
        }

        val builder = NotificationCompat.Builder(context, CHANNEL_ONGOING)
            .setSmallIcon(android.R.drawable.ic_menu_mylocation)
            .setContentTitle(title)
            .setContentText(text)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .apply { appContentIntent(context)?.let { setContentIntent(it) } }

        if (state == TrackingState.Running) {
            builder.addAction(
                0,
                "一時停止",
                servicePendingIntent(context, TrackingForegroundService.ACTION_PAUSE, 201),
            )
        } else if (state == TrackingState.Paused) {
            builder.addAction(
                0,
                "再開",
                servicePendingIntent(context, TrackingForegroundService.ACTION_RESUME, 202),
            )
        }
        builder.addAction(
            0,
            "終了",
            servicePendingIntent(context, TrackingForegroundService.ACTION_STOP, 203),
        )
        return builder.build()
    }

    fun postStationNotification(
        context: Context,
        nearest: NearbyStation,
        isAccessed: Boolean,
        distinctAccessNotification: Boolean,
        silent: Boolean,
        // Pre-record classification for the 赤新/黄新/今日新/済 badge. The
        // caller classifies from access facts taken before any auto-fill
        // this fix performed, so a just-recorded red station still badges
        // 赤新. Null falls back to the accessed/unaccessed wording.
        newStationState: NewStationState? = null,
    ) {
        if (!canPostNotifications(context)) return
        val channelId = stationChannelId(isAccessed, distinctAccessNotification, newStationState)
        val badge = badgeLabel(isAccessed, newStationState)
        val notification = NotificationCompat.Builder(context, channelId)
            .setSmallIcon(android.R.drawable.ic_menu_mylocation)
            .setContentTitle("${nearest.station.name}（$badge）")
            .setContentText("${nearest.station.primaryLineName} / ${formatDistance(nearest.displayDistanceMeters)}")
            .setAutoCancel(true)
            .setSilent(silent)
            .apply { appContentIntent(context)?.let { setContentIntent(it) } }
            .build()
        // Single ID on purpose: this is "the current nearest station", so a
        // newer fix replaces the previous station notification.
        notifySafely(context, NOTIFICATION_ID_STATION, notification)
    }

    /**
     * Repeating re-notify timer notification for the station that is still
     * nearest. Reuses the station channel and [NOTIFICATION_ID_STATION] so
     * it replaces the change notification instead of stacking. The distance
     * is the last fix's distance; [elapsedMinutes] is how long the station
     * has been nearest.
     */
    fun postReNotifyNotification(
        context: Context,
        nearest: NearbyStation,
        isAccessed: Boolean,
        distinctAccessNotification: Boolean,
        silent: Boolean,
        elapsedMinutes: Long,
        // Fired while paused (position not updated since the pause).
        isPaused: Boolean = false,
        // Classification re-evaluated at timer fire time (month/day
        // boundary crossed while staying badges 黄新/今日新).
        newStationState: NewStationState? = null,
    ) {
        if (!canPostNotifications(context)) return
        val channelId = stationChannelId(isAccessed, distinctAccessNotification, newStationState)
        val badge = badgeLabel(isAccessed, newStationState)
        val notification = NotificationCompat.Builder(context, channelId)
            .setSmallIcon(android.R.drawable.ic_menu_mylocation)
            .setContentTitle("${nearest.station.name}（リマインダ通知・$badge）")
            .setContentText(
                "${nearest.station.primaryLineName} / ${formatDistance(nearest.displayDistanceMeters)}" +
                    "・最寄駅になってから約${elapsedMinutes.coerceAtLeast(1L)}分" +
                    if (isPaused) "（一時停止中・位置未更新）" else "",
            )
            .setAutoCancel(true)
            .setSilent(silent)
            .apply { appContentIntent(context)?.let { setContentIntent(it) } }
            .build()
        notifySafely(context, NOTIFICATION_ID_STATION, notification)
    }

    /**
     * Paused movement detected, prompt mode: same station-notification
     * ID as the reminder, so the two replace each other instead of
     * stacking (unified pause loop, UX round 4).
     */
    fun postMovementPromptNotification(
        context: Context,
        nearest: NearbyStation?,
        silent: Boolean,
    ) {
        if (!canPostNotifications(context)) return
        ensureChannels(context)
        val title = nearest?.let { "移動を検知しました: ${it.station.name}" }
            ?: "移動を検知しました"
        val notification = NotificationCompat.Builder(context, CHANNEL_UNACCESSED)
            .setSmallIcon(android.R.drawable.ic_menu_mylocation)
            .setContentTitle(title)
            .setContentText("一時停止中に移動したようです。測位を再開しますか？")
            .setAutoCancel(true)
            .setSilent(silent)
            .apply { appContentIntent(context)?.let { setContentIntent(it) } }
            .addAction(
                0,
                "再開する",
                servicePendingIntent(context, TrackingForegroundService.ACTION_RESUME, 204),
            )
            .addAction(
                0,
                "このまま一時停止",
                servicePendingIntent(
                    context,
                    TrackingForegroundService.ACTION_DISMISS_MOVEMENT_PROMPT,
                    205,
                ),
            )
            .build()
        notifySafely(context, NOTIFICATION_ID_STATION, notification)
    }

    /** Auto-resume notice; replaces the prompt/reminder (same ID). */
    fun postMovementResumedNotification(context: Context, silent: Boolean) {
        if (!canPostNotifications(context)) return
        ensureChannels(context)
        val notification = NotificationCompat.Builder(context, CHANNEL_SYSTEM_ALERTS)
            .setSmallIcon(android.R.drawable.ic_menu_mylocation)
            .setContentTitle("移動を検知して再開しました")
            .setContentText("一時停止中の移動を検知したため、測位を自動で再開しました。")
            .setAutoCancel(true)
            .setSilent(silent)
            .apply { appContentIntent(context)?.let { setContentIntent(it) } }
            .build()
        notifySafely(context, NOTIFICATION_ID_STATION, notification)
    }

    fun cancelStationNotification(context: Context) {
        runCatching {
            NotificationManagerCompat.from(context).cancel(NOTIFICATION_ID_STATION)
        }
    }

    fun postTargetAlertNotification(
        context: Context,
        nearest: NearbyStation,
        effectiveRadiusMeters: Int,
        silent: Boolean,
        newStationState: NewStationState? = null,
    ) {
        if (!canPostNotifications(context)) return
        val badge = newStationState?.let(NewStationClassifier::badgeLabel)
        val title = if (badge != null) {
            "指定駅接近: ${nearest.station.name}（$badge）"
        } else {
            "指定駅接近: ${nearest.station.name}"
        }
        val notification = NotificationCompat.Builder(context, CHANNEL_TARGET_ALERT)
            .setSmallIcon(android.R.drawable.ic_menu_compass)
            .setContentTitle(title)
            .setContentText("${nearest.station.primaryLineName} / 約${formatDistance(nearest.displayDistanceMeters)}（通知半径 ${effectiveRadiusMeters}m）")
            .setAutoCancel(true)
            .setSilent(silent)
            .apply { appContentIntent(context)?.let { setContentIntent(it) } }
            .build()
        // Per-station tag: simultaneous alerts for different target stations
        // must coexist instead of overwriting each other under one ID.
        notifySafely(context, targetNotificationTag(nearest.station.stationId), NOTIFICATION_ID_TARGET, notification)
    }

    fun postSystemAlert(context: Context, title: String, message: String) {
        if (!canPostNotifications(context)) return
        ensureChannels(context)
        val notification = NotificationCompat.Builder(context, CHANNEL_SYSTEM_ALERTS)
            .setSmallIcon(android.R.drawable.ic_dialog_info)
            .setContentTitle(title)
            .setContentText(message)
            .setStyle(NotificationCompat.BigTextStyle().bigText(message))
            .setAutoCancel(true)
            .apply { appContentIntent(context)?.let { setContentIntent(it) } }
            .build()
        notifySafely(context, NOTIFICATION_ID_SYSTEM, notification)
    }

    /** 赤新/黄新/今日新/済 badge, falling back to accessed wording. */
    fun badgeLabel(isAccessed: Boolean, newStationState: NewStationState?): String =
        newStationState?.let(NewStationClassifier::badgeLabel)
            ?: if (isAccessed) "済" else "未アクセス"

    /**
     * Channel for a station notification. A new-station candidate
     * (赤新/黄新/今日新) always uses the unaccessed (alerting) channel,
     * even when this fix just auto-recorded it or it was accessed in a
     * previous month; an already-accessed station uses the accessed
     * channel only when distinct access notifications are enabled.
     */
    fun stationChannelId(
        isAccessed: Boolean,
        distinctAccessNotification: Boolean,
        newStationState: NewStationState?,
    ): String {
        val isCandidate = newStationState == NewStationState.RED_CANDIDATE ||
            newStationState == NewStationState.YELLOW_CANDIDATE ||
            newStationState == NewStationState.TODAY_CANDIDATE
        return if (isCandidate || !isAccessed || !distinctAccessNotification) {
            CHANNEL_UNACCESSED
        } else {
            CHANNEL_ACCESSED
        }
    }

    fun canPostNotifications(context: Context): Boolean =
        ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) ==
            PackageManager.PERMISSION_GRANTED

    fun targetNotificationTag(stationId: String): String = "target:$stationId"

    private fun notifySafely(context: Context, id: Int, notification: Notification) {
        runCatching {
            NotificationManagerCompat.from(context).notify(id, notification)
        }
    }

    private fun notifySafely(context: Context, tag: String, id: Int, notification: Notification) {
        runCatching {
            NotificationManagerCompat.from(context).notify(tag, id, notification)
        }
    }

    /** Tap target for every notification: open the app. Null if no launcher intent exists. */
    private fun appContentIntent(context: Context): PendingIntent? {
        val launch = context.packageManager.getLaunchIntentForPackage(context.packageName)
            ?: return null
        launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        return PendingIntent.getActivity(
            context,
            200,
            launch,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
    }

    private fun servicePendingIntent(context: Context, action: String, requestCode: Int): PendingIntent {
        val intent = Intent(context, TrackingForegroundService::class.java).apply {
            this.action = action
        }
        return PendingIntent.getService(
            context,
            requestCode,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
    }

    fun formatDistance(distanceMeters: Double): String = if (distanceMeters >= 1_000.0) {
        String.format("%.2f km", distanceMeters / 1_000.0)
    } else {
        "${distanceMeters.roundToInt()} m"
    }
}
