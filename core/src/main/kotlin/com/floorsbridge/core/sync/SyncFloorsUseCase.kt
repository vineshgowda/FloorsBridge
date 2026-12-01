package com.floorsbridge.core.sync

import com.floorsbridge.core.model.SyncFailureKind
import com.floorsbridge.core.model.SyncLogEntry
import com.floorsbridge.core.model.SyncResult
import com.floorsbridge.core.model.SyncTrigger
import com.floorsbridge.core.ports.ClockProvider
import com.floorsbridge.core.ports.HealthConnectFloorsSink
import com.floorsbridge.core.ports.SamsungFloorsSource
import com.floorsbridge.core.ports.SyncSourceException
import com.floorsbridge.core.ports.SyncStateStore
import java.time.Instant
import java.time.ZoneId
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.sync.Mutex

class SyncFloorsUseCase(
    private val samsungSource: SamsungFloorsSource,
    private val healthConnectSink: HealthConnectFloorsSink,
    private val stateStore: SyncStateStore,
    private val clock: ClockProvider = ClockProvider { Instant.now() },
    private val zoneIdProvider: () -> ZoneId = { ZoneId.systemDefault() },
) {
    private val mutex = Mutex()

    suspend fun execute(trigger: SyncTrigger): SyncResult {
        if (!mutex.tryLock()) {
            return SyncResult.SkippedAlreadyRunning
        }
        try {
            val now = clock.now()
            val zoneId = zoneIdProvider()
            return try {
                val state = stateStore.readState()
                val window = SyncWindowCalculator.compute(
                    trigger = trigger,
                    hasCompletedInitialSync = state.hasCompletedInitialSync,
                    now = now,
                    zoneId = zoneId,
                )
                val buckets = samsungSource.readHourlyTotals(
                    windowStart = window.start,
                    windowEnd = window.end,
                    zoneId = zoneId,
                )
                val records = BucketMapper.mapBuckets(
                    buckets = buckets,
                    now = now,
                    zoneId = zoneId,
                    version = now.toEpochMilli(),
                )
                for (batch in BucketMapper.chunk(records)) {
                    healthConnectSink.upsertFloors(batch)
                }

                val totalFloors = records.sumOf { it.floors }
                val todayStart = SyncWindowCalculator.todayWindow(now, zoneId).start
                val todayFloors = records
                    .filter { !it.startTime.isBefore(todayStart) }
                    .sumOf { it.floors }

                val logEntry = SyncLogEntry(
                    timestampEpochMillis = now.toEpochMilli(),
                    trigger = trigger,
                    success = true,
                    bucketsWritten = records.size,
                    totalFloors = totalFloors,
                )
                stateStore.recordSyncSuccess(
                    timestamp = now,
                    todayFloors = todayFloors,
                    logEntry = logEntry,
                )
                SyncResult.Success(
                    bucketsWritten = records.size,
                    totalFloorsInWindow = totalFloors,
                    todayFloors = todayFloors,
                    timestamp = now,
                )
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (sourceError: SyncSourceException) {
                recordAndReturnFailure(
                    now = now,
                    trigger = trigger,
                    kind = sourceError.kind,
                    message = sourceError.message ?: sourceError.kind.name,
                )
            } catch (unexpected: Throwable) {
                recordAndReturnFailure(
                    now = now,
                    trigger = trigger,
                    kind = SyncFailureKind.TRANSIENT,
                    message = unexpected.message ?: unexpected::class.simpleName.orEmpty(),
                )
            }
        } finally {
            mutex.unlock()
        }
    }

    private suspend fun recordAndReturnFailure(
        now: Instant,
        trigger: SyncTrigger,
        kind: SyncFailureKind,
        message: String,
    ): SyncResult.Failure {
        val logEntry = SyncLogEntry(
            timestampEpochMillis = now.toEpochMilli(),
            trigger = trigger,
            success = false,
            bucketsWritten = 0,
            totalFloors = 0.0,
            errorKind = kind,
            errorMessage = message,
        )
        stateStore.recordSyncFailure(logEntry)
        return SyncResult.Failure(kind = kind, message = message, timestamp = now)
    }
}
