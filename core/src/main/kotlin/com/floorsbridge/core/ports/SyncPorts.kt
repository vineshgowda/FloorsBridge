package com.floorsbridge.core.ports

import com.floorsbridge.core.model.HealthConnectFloorsRecord
import com.floorsbridge.core.model.HourlyFloorsBucket
import com.floorsbridge.core.model.SyncFailureKind
import com.floorsbridge.core.model.SyncLogEntry
import com.floorsbridge.core.model.SyncPreferencesState
import java.time.Instant
import java.time.ZoneId

interface SamsungFloorsSource {
    suspend fun readHourlyTotals(
        windowStart: Instant,
        windowEnd: Instant,
        zoneId: ZoneId,
    ): List<HourlyFloorsBucket>
}

interface HealthConnectFloorsSink {
    suspend fun upsertFloors(records: List<HealthConnectFloorsRecord>)
}

interface SyncStateStore {
    suspend fun readState(): SyncPreferencesState

    suspend fun recordSyncSuccess(
        timestamp: Instant,
        todayFloors: Double,
        logEntry: SyncLogEntry,
    )

    suspend fun recordSyncFailure(logEntry: SyncLogEntry)
}

fun interface ClockProvider {
    fun now(): Instant
}

class SyncSourceException(
    val kind: SyncFailureKind,
    message: String,
    cause: Throwable? = null,
) : Exception(message, cause)
