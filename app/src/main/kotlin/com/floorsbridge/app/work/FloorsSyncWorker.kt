package com.floorsbridge.app.work

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.ListenableWorker
import androidx.work.WorkerParameters
import com.floorsbridge.core.model.SyncFailureKind
import com.floorsbridge.core.model.SyncResult
import com.floorsbridge.core.model.SyncTrigger
import com.floorsbridge.core.sync.SyncFloorsUseCase

interface SyncUseCaseProvider {
    val syncFloorsUseCase: SyncFloorsUseCase
}

object WorkerResultMapper {
    const val MAX_RETRY_ATTEMPTS: Int = 3

    fun map(result: SyncResult, runAttemptCount: Int): ListenableWorker.Result {
        return when (result) {
            is SyncResult.Success,
            SyncResult.SkippedAlreadyRunning,
            -> ListenableWorker.Result.success()

            is SyncResult.Failure -> {
                if (result.kind == SyncFailureKind.TRANSIENT && runAttemptCount < MAX_RETRY_ATTEMPTS) {
                    ListenableWorker.Result.retry()
                } else {
                    ListenableWorker.Result.failure()
                }
            }
        }
    }
}

class FloorsSyncWorker(
    appContext: Context,
    params: WorkerParameters,
) : CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result {
        val provider = applicationContext as? SyncUseCaseProvider
            ?: return Result.failure()
        val syncResult = provider.syncFloorsUseCase.execute(SyncTrigger.AUTO)
        return WorkerResultMapper.map(syncResult, runAttemptCount)
    }
}
