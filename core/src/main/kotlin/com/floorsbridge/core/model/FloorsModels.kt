package com.floorsbridge.core.model

import java.time.Instant
import java.time.ZoneOffset

data class HourlyFloorsBucket(
    val startTime: Instant,
    val endTime: Instant,
    val floors: Double,
)

data class HealthConnectFloorsRecord(
    val startTime: Instant,
    val endTime: Instant,
    val startZoneOffset: ZoneOffset,
    val endZoneOffset: ZoneOffset,
    val floors: Double,
    val clientRecordId: String,
    val clientRecordVersion: Long,
)

enum class SyncTrigger {
    AUTO,
    MANUAL,
    BACKFILL_7D,
    BACKFILL_30D,
}

enum class SyncIntervalHours(val hours: Long) {
    TWO(2),
    SIX(6),
    TWELVE(12),
}

enum class SyncFailureKind {
    DEVELOPER_MODE_DISABLED,
    SAMSUNG_NOT_INSTALLED,
    SAMSUNG_PERMISSION_DENIED,
    HEALTH_CONNECT_UNAVAILABLE,
    HEALTH_CONNECT_PERMISSION_DENIED,
    TRANSIENT,
    UNKNOWN,
}

sealed interface SyncResult {
    data class Success(
        val bucketsWritten: Int,
        val totalFloorsInWindow: Double,
        val todayFloors: Double,
        val timestamp: Instant,
    ) : SyncResult

    data object SkippedAlreadyRunning : SyncResult

    data class Failure(
        val kind: SyncFailureKind,
        val message: String,
        val timestamp: Instant,
    ) : SyncResult
}

data class SyncLogEntry(
    val timestampEpochMillis: Long,
    val trigger: SyncTrigger,
    val success: Boolean,
    val bucketsWritten: Int,
    val totalFloors: Double,
    val errorKind: SyncFailureKind? = null,
    val errorMessage: String? = null,
)

data class SyncPreferencesState(
    val autoSyncEnabled: Boolean = true,
    val interval: SyncIntervalHours = SyncIntervalHours.SIX,
    val hasCompletedInitialSync: Boolean = false,
    val lastSuccessEpochMillis: Long? = null,
    val lastTodayFloors: Double = 0.0,
    val recentLogs: List<SyncLogEntry> = emptyList(),
)
