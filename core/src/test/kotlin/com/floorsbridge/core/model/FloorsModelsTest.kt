package com.floorsbridge.core.model

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class FloorsModelsTest {
    @Test
    fun `default preferences enable auto sync every 6 hours`() {
        val state = SyncPreferencesState()
        assertTrue(state.autoSyncEnabled)
        assertEquals(SyncIntervalHours.SIX, state.interval)
        assertEquals(6L, state.interval.hours)
        assertFalse(state.hasCompletedInitialSync)
    }
}
