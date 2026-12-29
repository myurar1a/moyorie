package io.github.myurar1a.moyorie.core.database.preferences

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.floatPreferencesKey
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import io.github.myurar1a.moyorie.core.model.DeviceLocalState
import io.github.myurar1a.moyorie.core.model.HudAnchorEdge
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map

private val Context.deviceLocalStateStore: DataStore<Preferences> by preferencesDataStore(
    name = "device_local_state",
)

/**
 * Device-local transient UI & DB maintenance state (`device_local_state.preferences_pb`).
 * Strictly excluded from JSON backups.
 */
class DeviceLocalStateDataSource(
    private val dataStore: DataStore<Preferences>,
) {
    constructor(context: Context) : this(context.applicationContext.deviceLocalStateStore)

    val state: Flow<DeviceLocalState> = dataStore.data.map { prefs ->
        val anchorName = prefs[KEY_MINI_HUD_ANCHOR_EDGE]
        val anchor = anchorName?.let { name ->
            HudAnchorEdge.entries.firstOrNull { it.name == name }
        } ?: HudAnchorEdge.END
        DeviceLocalState(
            miniHudAnchorEdge = anchor,
            miniHudPosXRatio = (prefs[KEY_MINI_HUD_POS_X_RATIO] ?: 1.0f).coerceIn(0.0f, 1.0f),
            miniHudPosYRatio = (prefs[KEY_MINI_HUD_POS_Y_RATIO] ?: 0.25f).coerceIn(0.0f, 1.0f),
            miniHudCollapsed = prefs[KEY_MINI_HUD_COLLAPSED] ?: false,
            pendingVacuumDeletedTrackCount = (prefs[KEY_PENDING_VACUUM_COUNT] ?: 0).coerceAtLeast(0),
            lastTrackVacuumAtMs = prefs[KEY_LAST_VACUUM_AT_MS] ?: 0L,
            stationDbMainEtag = prefs[KEY_STATION_DB_MAIN_ETAG],
            stationDbMainEtagVersionTag = prefs[KEY_STATION_DB_MAIN_ETAG_VERSION],
            stationDbExtraEtag = prefs[KEY_STATION_DB_EXTRA_ETAG],
            stationDbExtraEtagVersionTag = prefs[KEY_STATION_DB_EXTRA_ETAG_VERSION],
        )
    }

    suspend fun get(): DeviceLocalState = state.first()

    suspend fun updateHudPosition(
        anchorEdge: HudAnchorEdge,
        posXRatio: Float,
        posYRatio: Float,
        collapsed: Boolean,
    ) {
        dataStore.edit { prefs ->
            prefs[KEY_MINI_HUD_ANCHOR_EDGE] = anchorEdge.name
            prefs[KEY_MINI_HUD_POS_X_RATIO] = posXRatio.coerceIn(0.0f, 1.0f)
            prefs[KEY_MINI_HUD_POS_Y_RATIO] = posYRatio.coerceIn(0.0f, 1.0f)
            prefs[KEY_MINI_HUD_COLLAPSED] = collapsed
        }
    }

    suspend fun addPendingVacuumDeletedCount(deletedRows: Int): Int {
        if (deletedRows <= 0) return get().pendingVacuumDeletedTrackCount
        var updated = 0
        dataStore.edit { prefs ->
            val current = (prefs[KEY_PENDING_VACUUM_COUNT] ?: 0).coerceAtLeast(0)
            updated = (current.toLong() + deletedRows).coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
            prefs[KEY_PENDING_VACUUM_COUNT] = updated
        }
        return updated
    }

    /**
     * Records a completed VACUUM by subtracting [consumedCount] (the pending
     * count observed before the VACUUM started) instead of resetting to zero,
     * so deletions recorded concurrently while VACUUM ran are not lost.
     * Returns the remaining pending count.
     */
    suspend fun markVacuumCompleted(nowMs: Long, consumedCount: Int): Int {
        var remaining = 0
        dataStore.edit { prefs ->
            val current = (prefs[KEY_PENDING_VACUUM_COUNT] ?: 0).coerceAtLeast(0)
            remaining = (current - consumedCount.coerceAtLeast(0)).coerceAtLeast(0)
            prefs[KEY_PENDING_VACUUM_COUNT] = remaining
            prefs[KEY_LAST_VACUUM_AT_MS] = nowMs
        }
        return remaining
    }

    /** Atomically stores the station-DB latest_info ETags with their version tags. */
    suspend fun updateStationDbEtages(
        mainEtag: String?,
        mainVersionTag: String?,
        extraEtag: String?,
        extraVersionTag: String?,
    ) {
        dataStore.edit { prefs ->
            if (mainEtag.isNullOrBlank() || mainVersionTag.isNullOrBlank()) {
                prefs.remove(KEY_STATION_DB_MAIN_ETAG)
                prefs.remove(KEY_STATION_DB_MAIN_ETAG_VERSION)
            } else {
                prefs[KEY_STATION_DB_MAIN_ETAG] = mainEtag
                prefs[KEY_STATION_DB_MAIN_ETAG_VERSION] = mainVersionTag
            }
            if (extraEtag.isNullOrBlank() || extraVersionTag.isNullOrBlank()) {
                prefs.remove(KEY_STATION_DB_EXTRA_ETAG)
                prefs.remove(KEY_STATION_DB_EXTRA_ETAG_VERSION)
            } else {
                prefs[KEY_STATION_DB_EXTRA_ETAG] = extraEtag
                prefs[KEY_STATION_DB_EXTRA_ETAG_VERSION] = extraVersionTag
            }
        }
    }

    companion object {
        const val FILE_NAME = "device_local_state.preferences_pb"
        private val KEY_MINI_HUD_ANCHOR_EDGE = stringPreferencesKey("mini_hud_anchor_edge")
        private val KEY_MINI_HUD_POS_X_RATIO = floatPreferencesKey("mini_hud_pos_x_ratio")
        private val KEY_MINI_HUD_POS_Y_RATIO = floatPreferencesKey("mini_hud_pos_y_ratio")
        private val KEY_MINI_HUD_COLLAPSED = booleanPreferencesKey("mini_hud_collapsed")
        private val KEY_PENDING_VACUUM_COUNT = intPreferencesKey("pending_vacuum_deleted_track_count")
        private val KEY_LAST_VACUUM_AT_MS = longPreferencesKey("last_track_vacuum_at_ms")
        private val KEY_STATION_DB_MAIN_ETAG = stringPreferencesKey("station_db_main_etag")
        private val KEY_STATION_DB_MAIN_ETAG_VERSION =
            stringPreferencesKey("station_db_main_etag_version_tag")
        private val KEY_STATION_DB_EXTRA_ETAG = stringPreferencesKey("station_db_extra_etag")
        private val KEY_STATION_DB_EXTRA_ETAG_VERSION =
            stringPreferencesKey("station_db_extra_etag_version_tag")
    }
}
