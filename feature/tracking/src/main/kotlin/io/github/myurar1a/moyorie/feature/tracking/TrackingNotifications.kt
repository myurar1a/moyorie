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
    ): Notification {
        val title = when (state) {
            TrackingState.Running -> nearest?.let { "最寄り: ${it.station.name}" } ?: "測位中..."
            TrackingState.Paused -> "一時停止中"
            TrackingState.Stopped -> "停止中"
        }
        val text = when (state) {
            // A dead location stream must be visible on the ongoing
            // notification, not only in UI state.
            TrackingState.Running -> errorMessage ?: nearest?.let {
                val dist = formatDistance(it.distanceMeters)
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
    ) {
        if (!canPostNotifications(context)) return
        val channelId = if (!isAccessed || !distinctAccessNotification) {
            CHANNEL_UNACCESSED
        } else {
            CHANNEL_ACCESSED
        }
        val badge = if (isAccessed) "アクセス済" else "未アクセス"
        val notification = NotificationCompat.Builder(context, channelId)
            .setSmallIcon(android.R.drawable.ic_menu_mylocation)
            .setContentTitle("${nearest.station.name}（$badge）")
            .setContentText("${nearest.station.primaryLineName} / ${formatDistance(nearest.distanceMeters)}")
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
    ) {
        if (!canPostNotifications(context)) return
        val channelId = if (!isAccessed || !distinctAccessNotification) {
            CHANNEL_UNACCESSED
        } else {
            CHANNEL_ACCESSED
        }
        val notification = NotificationCompat.Builder(context, channelId)
            .setSmallIcon(android.R.drawable.ic_menu_mylocation)
            .setContentTitle("${nearest.station.name}（再通知）")
            .setContentText(
                "${nearest.station.primaryLineName} / ${formatDistance(nearest.distanceMeters)}" +
                    "・最寄駅になってから約${elapsedMinutes.coerceAtLeast(1L)}分",
            )
            .setAutoCancel(true)
            .setSilent(silent)
            .apply { appContentIntent(context)?.let { setContentIntent(it) } }
            .build()
        notifySafely(context, NOTIFICATION_ID_STATION, notification)
    }

    fun postTargetAlertNotification(
        context: Context,
        nearest: NearbyStation,
        effectiveRadiusMeters: Int,
        silent: Boolean,
    ) {
        if (!canPostNotifications(context)) return
        val notification = NotificationCompat.Builder(context, CHANNEL_TARGET_ALERT)
            .setSmallIcon(android.R.drawable.ic_menu_compass)
            .setContentTitle("指定駅接近: ${nearest.station.name}")
            .setContentText("${nearest.station.primaryLineName} / 約${formatDistance(nearest.distanceMeters)}（通知半径 ${effectiveRadiusMeters}m）")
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
