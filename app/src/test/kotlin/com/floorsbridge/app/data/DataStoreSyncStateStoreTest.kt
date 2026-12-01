package com.floorsbridge.app.data

import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import com.floorsbridge.core.model.SyncIntervalHours
import com.floorsbridge.core.model.SyncLogEntry
import com.floorsbridge.core.model.SyncTrigger
import java.io.File
import java.time.Instant
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir

class DataStoreSyncStateStoreTest {

    @Test
    fun `persists autoSync interval and initial sync flags`(@TempDir tempDir: File) = runTest {
        val dataStore = PreferenceDataStoreFactory.create(scope = backgroundScope) {
            File(tempDir, "prefs1.preferences_pb")
        }
        val store = DataStoreSyncStateStore(dataStore)

        store.setAutoSyncEnabled(false)
        store.setInterval(SyncIntervalHours.TWELVE)
        val ts = Instant.parse("2026-12-01T14:00:00Z")
        store.recordSyncSuccess(
            timestamp = ts,
            todayFloors = 9.0,
            logEntry = SyncLogEntry(ts.toEpochMilli(), SyncTrigger.MANUAL, true, 3, 9.0),
        )

        val state = store.readState()
        assertFalse(state.autoSyncEnabled)
        assertEquals(SyncIntervalHours.TWELVE, state.interval)
        assertTrue(state.hasCompletedInitialSync)
        assertEquals(ts.toEpochMilli(), state.lastSuccessEpochMillis)
        assertEquals(9.0, state.lastTodayFloors)
        assertEquals(1, state.recentLogs.size)
    }

    @Test
    fun `caps recentLogs to 20 newest entries in reverse chronological order`(@TempDir tempDir: File) = runTest {
        val dataStore = PreferenceDataStoreFactory.create(scope = backgroundScope) {
            File(tempDir, "prefs2.preferences_pb")
        }
        val store = DataStoreSyncStateStore(dataStore)

        for (i in 1..25) {
            val ts = Instant.ofEpochMilli(i * 1000L)
            store.recordSyncSuccess(
                timestamp = ts,
                todayFloors = i.toDouble(),
                logEntry = SyncLogEntry(ts.toEpochMilli(), SyncTrigger.AUTO, true, 1, i.toDouble()),
            )
        }

        val logs = store.readState().recentLogs
        assertEquals(20, logs.size)
        assertEquals(25_000L, logs.first().timestampEpochMillis)
        assertEquals(6_000L, logs.last().timestampEpochMillis)
    }

    @Test
    fun `recovers gracefully from corrupt log JSON`(@TempDir tempDir: File) = runTest {
        val dataStore = PreferenceDataStoreFactory.create(scope = backgroundScope) {
            File(tempDir, "prefs3.preferences_pb")
        }
        dataStore.edit { prefs ->
            prefs[stringPreferencesKey(DataStoreSyncStateStore.KEY_RECENT_LOGS)] = "{not valid json"
        }
        val store = DataStoreSyncStateStore(dataStore)

        val state = store.readState()
        assertTrue(state.recentLogs.isEmpty())
    }
}
