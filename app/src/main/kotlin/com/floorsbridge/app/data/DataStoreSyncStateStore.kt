package com.floorsbridge.app.data

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.doublePreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import com.floorsbridge.core.model.SyncIntervalHours
import com.floorsbridge.core.model.SyncLogEntry
import com.floorsbridge.core.model.SyncPreferencesState
import com.floorsbridge.core.ports.SyncStateStore
import com.google.gson.Gson
import com.google.gson.reflect.TypeToken
import java.time.Instant
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map

interface SyncPreferencesRepository : SyncStateStore {
    val stateFlow: Flow<SyncPreferencesState>
    suspend fun setAutoSyncEnabled(enabled: Boolean)
    suspend fun setInterval(interval: SyncIntervalHours)
}

class DataStoreSyncStateStore(
    private val dataStore: DataStore<Preferences>,
    private val gson: Gson = Gson(),
) : SyncPreferencesRepository {

    override val stateFlow: Flow<SyncPreferencesState> = dataStore.data.map { prefs ->
        val autoSync = prefs[AUTO_SYNC_KEY] ?: true
        val intervalHours = prefs[INTERVAL_HOURS_KEY] ?: SyncIntervalHours.SIX.hours
        val interval = SyncIntervalHours.entries.firstOrNull { it.hours == intervalHours }
            ?: SyncIntervalHours.SIX
        SyncPreferencesState(
            autoSyncEnabled = autoSync,
            interval = interval,
            hasCompletedInitialSync = prefs[INITIAL_SYNC_DONE_KEY] ?: false,
            lastSuccessEpochMillis = prefs[LAST_SUCCESS_EPOCH_KEY],
            lastTodayFloors = prefs[LAST_TODAY_FLOORS_KEY] ?: 0.0,
            recentLogs = decodeLogs(prefs[RECENT_LOGS_KEY]),
        )
    }

    override suspend fun readState(): SyncPreferencesState = stateFlow.first()

    override suspend fun setAutoSyncEnabled(enabled: Boolean) {
        dataStore.edit { prefs ->
            prefs[AUTO_SYNC_KEY] = enabled
        }
    }

    override suspend fun setInterval(interval: SyncIntervalHours) {
        dataStore.edit { prefs ->
            prefs[INTERVAL_HOURS_KEY] = interval.hours
        }
    }

    override suspend fun recordSyncSuccess(
        timestamp: Instant,
        todayFloors: Double,
        logEntry: SyncLogEntry,
    ) {
        dataStore.edit { prefs ->
            prefs[INITIAL_SYNC_DONE_KEY] = true
            prefs[LAST_SUCCESS_EPOCH_KEY] = timestamp.toEpochMilli()
            prefs[LAST_TODAY_FLOORS_KEY] = todayFloors
            val updatedLogs = (listOf(logEntry) + decodeLogs(prefs[RECENT_LOGS_KEY]))
                .take(MAX_LOG_ENTRIES)
            prefs[RECENT_LOGS_KEY] = gson.toJson(updatedLogs)
        }
    }

    override suspend fun recordSyncFailure(logEntry: SyncLogEntry) {
        dataStore.edit { prefs ->
            val updatedLogs = (listOf(logEntry) + decodeLogs(prefs[RECENT_LOGS_KEY]))
                .take(MAX_LOG_ENTRIES)
            prefs[RECENT_LOGS_KEY] = gson.toJson(updatedLogs)
        }
    }

    private fun decodeLogs(raw: String?): List<SyncLogEntry> {
        if (raw.isNullOrBlank()) return emptyList()
        return runCatching {
            val type = object : TypeToken<List<SyncLogEntry>>() {}.type
            gson.fromJson<List<SyncLogEntry>>(raw, type).orEmpty()
        }.getOrElse { emptyList() }
    }

    companion object {
        const val MAX_LOG_ENTRIES: Int = 20
        const val KEY_RECENT_LOGS: String = "recent_logs_json"

        private val AUTO_SYNC_KEY = booleanPreferencesKey("auto_sync_enabled")
        private val INTERVAL_HOURS_KEY = longPreferencesKey("sync_interval_hours")
        private val INITIAL_SYNC_DONE_KEY = booleanPreferencesKey("has_completed_initial_sync")
        private val LAST_SUCCESS_EPOCH_KEY = longPreferencesKey("last_success_epoch_millis")
        private val LAST_TODAY_FLOORS_KEY = doublePreferencesKey("last_today_floors")
        private val RECENT_LOGS_KEY = stringPreferencesKey(KEY_RECENT_LOGS)
    }
}
