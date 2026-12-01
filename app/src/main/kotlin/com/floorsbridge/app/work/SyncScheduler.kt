package com.floorsbridge.app.work

import androidx.work.BackoffPolicy
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import com.floorsbridge.core.model.SyncIntervalHours
import java.util.concurrent.TimeUnit

interface SyncScheduler {
    fun applySchedule(enabled: Boolean, interval: SyncIntervalHours)
}

class WorkManagerSyncScheduler(
    private val workManager: WorkManager,
) : SyncScheduler {

    override fun applySchedule(enabled: Boolean, interval: SyncIntervalHours) {
        if (!enabled) {
            workManager.cancelUniqueWork(UNIQUE_WORK_NAME)
            return
        }
        val request = PeriodicWorkRequestBuilder<FloorsSyncWorker>(
            interval.hours,
            TimeUnit.HOURS,
        )
            .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 30L, TimeUnit.MINUTES)
            .build()

        workManager.enqueueUniquePeriodicWork(
            UNIQUE_WORK_NAME,
            ExistingPeriodicWorkPolicy.UPDATE,
            request,
        )
    }

    companion object {
        const val UNIQUE_WORK_NAME: String = "floors_bridge_periodic_sync"
    }
}
