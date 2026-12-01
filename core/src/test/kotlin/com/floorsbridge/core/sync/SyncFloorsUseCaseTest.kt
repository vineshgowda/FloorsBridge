package com.floorsbridge.core.sync

import com.floorsbridge.core.model.HealthConnectFloorsRecord
import com.floorsbridge.core.model.HourlyFloorsBucket
import com.floorsbridge.core.model.SyncFailureKind
import com.floorsbridge.core.model.SyncLogEntry
import com.floorsbridge.core.model.SyncPreferencesState
import com.floorsbridge.core.model.SyncResult
import com.floorsbridge.core.model.SyncTrigger
import com.floorsbridge.core.ports.ClockProvider
import com.floorsbridge.core.ports.HealthConnectFloorsSink
import com.floorsbridge.core.ports.SamsungFloorsSource
import com.floorsbridge.core.ports.SyncSourceException
import com.floorsbridge.core.ports.SyncStateStore
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class SyncFloorsUseCaseTest {
    private val berlin = ZoneId.of("Europe/Berlin")
    private val now = Instant.parse("2026-12-01T14:30:00Z")

    private class FakeSamsungSource(
        var handler: suspend (Instant, Instant, ZoneId) -> List<HourlyFloorsBucket> = { _, _, _ -> emptyList() },
    ) : SamsungFloorsSource {
        val calls = mutableListOf<Pair<Instant, Instant>>()
        override suspend fun readHourlyTotals(
            windowStart: Instant,
            windowEnd: Instant,
            zoneId: ZoneId,
        ): List<HourlyFloorsBucket> {
            calls += windowStart to windowEnd
            return handler(windowStart, windowEnd, zoneId)
        }
    }

    private class FakeHealthConnectSink(
        var onUpsert: suspend (List<HealthConnectFloorsRecord>) -> Unit = {},
    ) : HealthConnectFloorsSink {
        val batches = mutableListOf<List<HealthConnectFloorsRecord>>()
        override suspend fun upsertFloors(records: List<HealthConnectFloorsRecord>) {
            batches += records
            onUpsert(records)
        }
    }

    private class FakeStateStore(
        var state: SyncPreferencesState = SyncPreferencesState(),
    ) : SyncStateStore {
        val recordedLogs = mutableListOf<SyncLogEntry>()
        override suspend fun readState(): SyncPreferencesState = state
        override suspend fun recordSyncSuccess(timestamp: Instant, todayFloors: Double, logEntry: SyncLogEntry) {
            recordedLogs += logEntry
            state = state.copy(
                hasCompletedInitialSync = true,
                lastSuccessEpochMillis = timestamp.toEpochMilli(),
                lastTodayFloors = todayFloors,
                recentLogs = listOf(logEntry) + state.recentLogs,
            )
        }

        override suspend fun recordSyncFailure(logEntry: SyncLogEntry) {
            recordedLogs += logEntry
            state = state.copy(recentLogs = listOf(logEntry) + state.recentLogs)
        }
    }

    @Test
    fun `initial sync reads 7 days writes chunked batches computes todayFloors and marks initial sync done`() = runTest {
        val base = Instant.parse("2026-11-20T00:00:00Z")
        val historical = (0 until 248).map { i ->
            HourlyFloorsBucket(base.plusSeconds(i * 3600L), base.plusSeconds((i + 1) * 3600L), 1.0)
        }
        val todayBuckets = listOf(
            HourlyFloorsBucket(Instant.parse("2026-12-01T08:00:00Z"), Instant.parse("2026-12-01T09:00:00Z"), 3.0),
            HourlyFloorsBucket(Instant.parse("2026-12-01T14:00:00Z"), Instant.parse("2026-12-01T15:00:00Z"), 4.0),
        )
        val source = FakeSamsungSource { _, _, _ -> historical + todayBuckets }
        val sink = FakeHealthConnectSink()
        val store = FakeStateStore()
        val useCase = SyncFloorsUseCase(source, sink, store, ClockProvider { now }, { berlin })

        val result = useCase.execute(SyncTrigger.AUTO)

        assertTrue(result is SyncResult.Success)
        val success = result as SyncResult.Success
        assertEquals(250, success.bucketsWritten)
        assertEquals(255.0, success.totalFloorsInWindow)
        assertEquals(7.0, success.todayFloors)
        assertEquals(listOf(200, 50), sink.batches.map { it.size })
        assertEquals(LocalDate.of(2026, 11, 25).atStartOfDay(berlin).toInstant(), source.calls.single().first)
        assertTrue(store.state.hasCompletedInitialSync)
        assertEquals(7.0, store.state.lastTodayFloors)
        assertEquals(1, store.recordedLogs.size)
        assertTrue(store.recordedLogs.single().success)
    }

    @Test
    fun `empty window succeeds with zero records and does not call sink`() = runTest {
        val source = FakeSamsungSource { _, _, _ -> emptyList() }
        val sink = FakeHealthConnectSink()
        val store = FakeStateStore()
        val useCase = SyncFloorsUseCase(source, sink, store, ClockProvider { now }, { berlin })

        val result = useCase.execute(SyncTrigger.MANUAL)

        assertEquals(SyncResult.Success(0, 0.0, 0.0, now), result)
        assertTrue(sink.batches.isEmpty())
        assertTrue(store.state.hasCompletedInitialSync)
    }

    @Test
    fun `re-syncing same hour uses same clientRecordId with strictly higher version`() = runTest {
        var currentNow = Instant.parse("2026-12-01T14:15:00Z")
        val bucket = HourlyFloorsBucket(
            Instant.parse("2026-12-01T14:00:00Z"),
            Instant.parse("2026-12-01T15:00:00Z"),
            2.0,
        )
        val source = FakeSamsungSource { _, _, _ -> listOf(bucket) }
        val sink = FakeHealthConnectSink()
        val store = FakeStateStore(SyncPreferencesState(hasCompletedInitialSync = true))
        val useCase = SyncFloorsUseCase(source, sink, store, ClockProvider { currentNow }, { berlin })

        useCase.execute(SyncTrigger.MANUAL)
        currentNow = Instant.parse("2026-12-01T14:45:00Z")
        useCase.execute(SyncTrigger.MANUAL)

        val first = sink.batches[0].single()
        val second = sink.batches[1].single()
        assertEquals(first.clientRecordId, second.clientRecordId)
        assertTrue(second.clientRecordVersion > first.clientRecordVersion)
    }

    @Test
    fun `classifies SyncSourceException and records failure`() = runTest {
        val source = FakeSamsungSource { _, _, _ ->
            throw SyncSourceException(SyncFailureKind.DEVELOPER_MODE_DISABLED, "Enable Developer Mode")
        }
        val sink = FakeHealthConnectSink()
        val store = FakeStateStore()
        val useCase = SyncFloorsUseCase(source, sink, store, ClockProvider { now }, { berlin })

        val result = useCase.execute(SyncTrigger.MANUAL)

        assertTrue(result is SyncResult.Failure)
        val failure = result as SyncResult.Failure
        assertEquals(SyncFailureKind.DEVELOPER_MODE_DISABLED, failure.kind)
        assertEquals("Enable Developer Mode", failure.message)
        assertEquals(1, store.recordedLogs.size)
        assertEquals(SyncFailureKind.DEVELOPER_MODE_DISABLED, store.recordedLogs.single().errorKind)
    }

    @Test
    fun `classifies unexpected RuntimeException as TRANSIENT`() = runTest {
        val source = FakeSamsungSource { _, _, _ -> throw IllegalStateException("IPC timeout") }
        val sink = FakeHealthConnectSink()
        val store = FakeStateStore()
        val useCase = SyncFloorsUseCase(source, sink, store, ClockProvider { now }, { berlin })

        val result = useCase.execute(SyncTrigger.AUTO)

        assertTrue(result is SyncResult.Failure)
        assertEquals(SyncFailureKind.TRANSIENT, (result as SyncResult.Failure).kind)
    }

    @Test
    fun `concurrent calls coalesce via single-flight mutex`() = runTest {
        val started = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        val source = FakeSamsungSource { _, _, _ ->
            started.complete(Unit)
            release.await()
            emptyList()
        }
        val sink = FakeHealthConnectSink()
        val store = FakeStateStore()
        val useCase = SyncFloorsUseCase(source, sink, store, ClockProvider { now }, { berlin })

        val firstDeferred = async { useCase.execute(SyncTrigger.AUTO) }
        started.await()
        val secondResult = useCase.execute(SyncTrigger.MANUAL)
        release.complete(Unit)
        val firstResult = firstDeferred.await()

        assertEquals(SyncResult.SkippedAlreadyRunning, secondResult)
        assertTrue(firstResult is SyncResult.Success)
        assertEquals(1, source.calls.size)
        assertEquals(1, store.recordedLogs.size)
    }
}
