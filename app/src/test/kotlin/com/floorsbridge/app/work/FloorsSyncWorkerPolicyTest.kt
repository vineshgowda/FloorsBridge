package com.floorsbridge.app.work

import androidx.work.ListenableWorker
import com.floorsbridge.core.model.SyncFailureKind
import com.floorsbridge.core.model.SyncResult
import java.time.Instant
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class FloorsSyncWorkerPolicyTest {
    private val now = Instant.parse("2026-12-01T14:00:00Z")

    @Test
    fun `success and skipped map to worker success`() {
        assertEquals(
            ListenableWorker.Result.success(),
            WorkerResultMapper.map(SyncResult.Success(2, 5.0, 5.0, now), runAttemptCount = 0),
        )
        assertEquals(
            ListenableWorker.Result.success(),
            WorkerResultMapper.map(SyncResult.SkippedAlreadyRunning, runAttemptCount = 0),
        )
    }

    @Test
    fun `transient failure retries until attempt 3 then fails`() {
        val failure = SyncResult.Failure(SyncFailureKind.TRANSIENT, "IPC timeout", now)
        assertEquals(ListenableWorker.Result.retry(), WorkerResultMapper.map(failure, runAttemptCount = 0))
        assertEquals(ListenableWorker.Result.retry(), WorkerResultMapper.map(failure, runAttemptCount = 1))
        assertEquals(ListenableWorker.Result.retry(), WorkerResultMapper.map(failure, runAttemptCount = 2))
        assertEquals(ListenableWorker.Result.failure(), WorkerResultMapper.map(failure, runAttemptCount = 3))
    }

    @Test
    fun `developer mode and permission failures fail immediately without retry`() {
        val nonRetryable = listOf(
            SyncFailureKind.DEVELOPER_MODE_DISABLED,
            SyncFailureKind.SAMSUNG_NOT_INSTALLED,
            SyncFailureKind.SAMSUNG_PERMISSION_DENIED,
            SyncFailureKind.HEALTH_CONNECT_UNAVAILABLE,
            SyncFailureKind.HEALTH_CONNECT_PERMISSION_DENIED,
        )
        for (kind in nonRetryable) {
            val result = WorkerResultMapper.map(SyncResult.Failure(kind, "err", now), runAttemptCount = 0)
            assertEquals(ListenableWorker.Result.failure(), result, "Expected failure for $kind")
        }
    }
}
