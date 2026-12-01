package com.floorsbridge.app.ui

import android.app.Activity
import com.floorsbridge.app.data.HealthConnectGateway
import com.floorsbridge.app.data.SamsungHealthGateway
import com.floorsbridge.app.data.SyncPreferencesRepository
import com.floorsbridge.app.work.SyncScheduler
import com.floorsbridge.core.model.HealthConnectFloorsRecord
import com.floorsbridge.core.model.HourlyFloorsBucket
import com.floorsbridge.core.model.SyncFailureKind
import com.floorsbridge.core.model.SyncIntervalHours
import com.floorsbridge.core.model.SyncLogEntry
import com.floorsbridge.core.model.SyncPreferencesState
import com.floorsbridge.core.ports.ClockProvider
import com.floorsbridge.core.ports.SyncSourceException
import com.floorsbridge.core.sync.SyncFloorsUseCase
import java.time.Instant
import java.time.ZoneId
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test

@OptIn(ExperimentalCoroutinesApi::class)
class FloorsBridgeViewModelTest {
    private val testDispatcher = StandardTestDispatcher()
    private val now = Instant.parse("2026-12-01T14:30:00Z")
    private val berlin = ZoneId.of("Europe/Berlin")

    @BeforeEach
    fun setUp() {
        Dispatchers.setMain(testDispatcher)
    }

    @AfterEach
    fun tearDown() {
        Dispatchers.resetMain()
    }

    private class FakePreferencesRepository : SyncPreferencesRepository {
        private val flow = MutableStateFlow(SyncPreferencesState())
        override val stateFlow: Flow<SyncPreferencesState> = flow
        override suspend fun readState(): SyncPreferencesState = flow.value
        override suspend fun setAutoSyncEnabled(enabled: Boolean) {
            flow.update { it.copy(autoSyncEnabled = enabled) }
        }
        override suspend fun setInterval(interval: SyncIntervalHours) {
            flow.update { it.copy(interval = interval) }
        }
        override suspend fun recordSyncSuccess(timestamp: Instant, todayFloors: Double, logEntry: SyncLogEntry) {
            flow.update {
                it.copy(
                    hasCompletedInitialSync = true,
                    lastSuccessEpochMillis = timestamp.toEpochMilli(),
                    lastTodayFloors = todayFloors,
                    recentLogs = (listOf(logEntry) + it.recentLogs).take(20),
                )
            }
        }
        override suspend fun recordSyncFailure(logEntry: SyncLogEntry) {
            flow.update { it.copy(recentLogs = (listOf(logEntry) + it.recentLogs).take(20)) }
        }
    }

    private class FakeSamsungGateway(
        var installed: Boolean = true,
        var permissionGranted: Boolean = true,
        var handler: suspend () -> List<HourlyFloorsBucket> = { emptyList() },
    ) : SamsungHealthGateway {
        val windows = mutableListOf<Pair<Instant, Instant>>()
        override fun isSamsungHealthInstalled(): Boolean = installed
        override suspend fun hasReadPermission(): Boolean = permissionGranted
        override suspend fun requestReadPermission(activity: Activity): Boolean = permissionGranted
        override suspend fun readHourlyTotals(
            windowStart: Instant,
            windowEnd: Instant,
            zoneId: ZoneId,
        ): List<HourlyFloorsBucket> {
            windows += windowStart to windowEnd
            return handler()
        }
    }

    private class FakeHealthConnectGateway(
        var available: Boolean = true,
        var permissionGranted: Boolean = true,
    ) : HealthConnectGateway {
        val written = mutableListOf<HealthConnectFloorsRecord>()
        override fun isAvailable(): Boolean = available
        override suspend fun hasWritePermission(): Boolean = permissionGranted
        override fun requiredPermissions(): Set<String> = setOf("WRITE_FLOORS")
        override suspend fun upsertFloors(records: List<HealthConnectFloorsRecord>) {
            written += records
        }
    }

    private class FakeScheduler : SyncScheduler {
        val calls = mutableListOf<Pair<Boolean, SyncIntervalHours>>()
        override fun applySchedule(enabled: Boolean, interval: SyncIntervalHours) {
            calls += enabled to interval
        }
    }

    @Test
    fun `initial refresh computes setup allReady and applies schedule`() = runTest(testDispatcher) {
        val store = FakePreferencesRepository()
        val samsung = FakeSamsungGateway()
        val hc = FakeHealthConnectGateway()
        val scheduler = FakeScheduler()
        val useCase = SyncFloorsUseCase(samsung, hc, store, ClockProvider { now }, { berlin })

        val vm = FloorsBridgeViewModel(store, samsung, hc, scheduler, useCase)
        advanceUntilIdle()

        assertTrue(vm.uiState.value.setup.allReady)
        assertEquals(listOf(true to SyncIntervalHours.SIX), scheduler.calls)
    }

    @Test
    fun `interval and autoSync changes persist and reschedule WorkManager`() = runTest(testDispatcher) {
        val store = FakePreferencesRepository()
        val scheduler = FakeScheduler()
        val samsung = FakeSamsungGateway()
        val hc = FakeHealthConnectGateway()
        val vm = FloorsBridgeViewModel(
            store,
            samsung,
            hc,
            scheduler,
            SyncFloorsUseCase(samsung, hc, store, ClockProvider { now }, { berlin }),
        )
        advanceUntilIdle()

        vm.onIntervalSelected(SyncIntervalHours.TWO)
        advanceUntilIdle()
        vm.onAutoSyncToggled(false)
        advanceUntilIdle()

        assertEquals(SyncIntervalHours.TWO, vm.uiState.value.prefs.interval)
        assertFalse(vm.uiState.value.prefs.autoSyncEnabled)
        assertEquals(true to SyncIntervalHours.TWO, scheduler.calls[scheduler.calls.size - 2])
        assertEquals(false to SyncIntervalHours.TWO, scheduler.calls.last())
    }

    @Test
    fun `syncNow and backfill actions run sync and clear isSyncing`() = runTest(testDispatcher) {
        val store = FakePreferencesRepository()
        val samsung = FakeSamsungGateway {
            listOf(
                HourlyFloorsBucket(
                    Instant.parse("2026-12-01T14:00:00Z"),
                    Instant.parse("2026-12-01T15:00:00Z"),
                    4.0,
                ),
            )
        }
        val hc = FakeHealthConnectGateway()
        val vm = FloorsBridgeViewModel(
            store,
            samsung,
            hc,
            FakeScheduler(),
            SyncFloorsUseCase(samsung, hc, store, ClockProvider { now }, { berlin }),
        )
        advanceUntilIdle()

        vm.syncNow()
        advanceUntilIdle()
        assertFalse(vm.uiState.value.isSyncing)
        assertEquals(4.0, vm.uiState.value.prefs.lastTodayFloors)

        vm.backfill7Days()
        advanceUntilIdle()
        vm.backfill30Days()
        advanceUntilIdle()
        assertEquals(3, samsung.windows.size)
    }

    @Test
    fun `failure surfaces actionable banner message`() = runTest(testDispatcher) {
        val store = FakePreferencesRepository()
        val samsung = FakeSamsungGateway {
            throw SyncSourceException(SyncFailureKind.DEVELOPER_MODE_DISABLED, "Enable Developer Mode in Samsung Health")
        }
        val hc = FakeHealthConnectGateway()
        val vm = FloorsBridgeViewModel(
            store,
            samsung,
            hc,
            FakeScheduler(),
            SyncFloorsUseCase(samsung, hc, store, ClockProvider { now }, { berlin }),
        )
        advanceUntilIdle()

        vm.syncNow()
        advanceUntilIdle()

        assertFalse(vm.uiState.value.isSyncing)
        assertEquals("Enable Developer Mode in Samsung Health", vm.uiState.value.statusBanner)
    }

    @Test
    fun `requestSamsungPermission surfaces error message in banner when Developer Mode is off`() = runTest(testDispatcher) {
        val store = FakePreferencesRepository()
        val samsung = object : SamsungHealthGateway {
            override fun isSamsungHealthInstalled(): Boolean = true
            override suspend fun hasReadPermission(): Boolean = false
            override suspend fun requestReadPermission(activity: Activity): Boolean {
                throw SyncSourceException(
                    SyncFailureKind.DEVELOPER_MODE_DISABLED,
                    "Enable Developer Mode for Data Read in Samsung Health.",
                )
            }
            override suspend fun readHourlyTotals(windowStart: Instant, windowEnd: Instant, zoneId: ZoneId) = emptyList<HourlyFloorsBucket>()
        }
        val hc = FakeHealthConnectGateway()
        val vm = FloorsBridgeViewModel(
            store,
            samsung,
            hc,
            FakeScheduler(),
            SyncFloorsUseCase(samsung, hc, store, ClockProvider { now }, { berlin }),
        )
        advanceUntilIdle()

        vm.requestSamsungPermission {
            throw SyncSourceException(
                SyncFailureKind.DEVELOPER_MODE_DISABLED,
                "Enable Developer Mode for Data Read in Samsung Health.",
            )
        }
        advanceUntilIdle()

        assertEquals("Enable Developer Mode for Data Read in Samsung Health.", vm.uiState.value.statusBanner)
    }

    @Test
    fun `displayedTodayFloors returns null when last sync was yesterday and value when today`() {
        val yesterdayEpoch = Instant.parse("2026-11-30T21:00:00Z").toEpochMilli()
        val todayEpoch = Instant.parse("2026-12-01T10:00:00Z").toEpochMilli()
        val todayDate = java.time.LocalDate.of(2026, 12, 1)

        assertEquals(null, displayedTodayFloors(yesterdayEpoch, 12.0, todayDate, berlin))
        assertEquals(12.0, displayedTodayFloors(todayEpoch, 12.0, todayDate, berlin))
        assertEquals(null, displayedTodayFloors(null, 12.0, todayDate, berlin))
    }
}
