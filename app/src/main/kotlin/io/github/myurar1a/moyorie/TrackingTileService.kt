package io.github.myurar1a.moyorie

import android.Manifest
import android.app.AlertDialog
import android.content.pm.PackageManager
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import androidx.core.content.ContextCompat
import dagger.hilt.android.AndroidEntryPoint
import io.github.myurar1a.moyorie.core.model.TrackingState
import io.github.myurar1a.moyorie.feature.tracking.StartTrigger
import io.github.myurar1a.moyorie.feature.tracking.TrackingForegroundService
import io.github.myurar1a.moyorie.feature.tracking.TrackingNotifications
import io.github.myurar1a.moyorie.feature.tracking.TrackingStateHolder
import javax.inject.Inject

/**
 * Quick Settings Tile controlling [TrackingForegroundService].
 * Strict rule (AGENTS.md / docs/03 §3): When starting from [TrackingState.Stopped] without
 * required location permissions, MUST NOT auto-launch MainActivity. Post guidance notification
 * (or fallback tile subtitle / dialog when POST_NOTIFICATIONS is denied).
 */
@AndroidEntryPoint
class TrackingTileService : TileService() {

    @Inject
    lateinit var trackingStateHolder: TrackingStateHolder

    override fun onStartListening() {
        super.onStartListening()
        syncTileUi()
    }

    override fun onClick() {
        super.onClick()
        // Render the intended state immediately: the service transition is
        // asynchronous, and re-reading the snapshot here would redraw the
        // pre-click state. The service calls requestListeningState after
        // every transition, which re-syncs the tile with the actual state
        // (including a failed start).
        when (trackingStateHolder.snapshot.value.trackingState) {
            TrackingState.Running -> {
                startService(TrackingForegroundService.createActionIntent(this, TrackingForegroundService.ACTION_PAUSE))
                renderTile(TrackingState.Paused, "一時停止中")
            }
            TrackingState.Paused -> {
                startService(TrackingForegroundService.createActionIntent(this, TrackingForegroundService.ACTION_RESUME))
                renderTile(TrackingState.Running, "測位中")
            }
            TrackingState.Stopped -> {
                val hasFine = hasPermission(Manifest.permission.ACCESS_FINE_LOCATION)
                val hasBg = hasPermission(Manifest.permission.ACCESS_BACKGROUND_LOCATION)
                if (!hasFine || !hasBg) {
                    notifyMissingPermissions()
                    return
                }
                if (TrackingForegroundService.startForegroundSafely(this, StartTrigger.QUICK_TILE)) {
                    renderTile(TrackingState.Running, "測位中")
                } else {
                    syncTileUi()
                }
            }
        }
    }

    private fun notifyMissingPermissions() {
        val message = "タイルから測位を開始するには、位置情報（正確な位置＋常に許可）が必要です。moyorie を開いて権限を設定してください。"
        if (TrackingNotifications.canPostNotifications(this)) {
            TrackingNotifications.postSystemAlert(this, "測位権限が不足しています", message)
        } else {
            qsTile?.apply {
                state = Tile.STATE_INACTIVE
                subtitle = "権限未許可（設定確認）"
                updateTile()
            }
            runCatching {
                showDialog(
                    AlertDialog.Builder(this)
                        .setTitle("測位権限が不足しています")
                        .setMessage(message)
                        .setPositiveButton("閉じる", null)
                        .create(),
                )
            }
        }
    }

    private fun syncTileUi() {
        val snapshot = trackingStateHolder.snapshot.value
        val subtitle = when (snapshot.trackingState) {
            TrackingState.Running ->
                snapshot.lastError ?: snapshot.nearestStation?.station?.name ?: "測位中"
            TrackingState.Paused -> "一時停止中"
            TrackingState.Stopped -> "停止中"
        }
        renderTile(snapshot.trackingState, subtitle)
    }

    private fun renderTile(state: TrackingState, subtitle: String) {
        val tile = qsTile ?: return
        tile.state = if (state == TrackingState.Running) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE
        tile.label = "moyorie"
        tile.subtitle = subtitle
        tile.updateTile()
    }

    private fun hasPermission(permission: String): Boolean =
        ContextCompat.checkSelfPermission(this, permission) == PackageManager.PERMISSION_GRANTED
}
