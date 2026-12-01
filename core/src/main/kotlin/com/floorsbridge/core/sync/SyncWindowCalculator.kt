package com.floorsbridge.core.sync

import com.floorsbridge.core.model.SyncTrigger
import java.time.Duration
import java.time.Instant
import java.time.ZoneId
import java.time.temporal.ChronoUnit

data class SyncWindow(
    val start: Instant,
    val end: Instant,
)

object SyncWindowCalculator {
    private const val ROUTINE_LOOKBACK_HOURS = 48L

    fun compute(
        trigger: SyncTrigger,
        hasCompletedInitialSync: Boolean,
        now: Instant,
        zoneId: ZoneId,
    ): SyncWindow {
        val start = when (trigger) {
            SyncTrigger.BACKFILL_7D -> startOfDaysAgo(now, zoneId, daysAgo = 6)
            SyncTrigger.BACKFILL_30D -> startOfDaysAgo(now, zoneId, daysAgo = 29)
            SyncTrigger.AUTO, SyncTrigger.MANUAL -> {
                if (!hasCompletedInitialSync) {
                    startOfDaysAgo(now, zoneId, daysAgo = 6)
                } else {
                    now.minus(Duration.ofHours(ROUTINE_LOOKBACK_HOURS)).truncatedTo(ChronoUnit.HOURS)
                }
            }
        }
        return SyncWindow(start = start, end = now)
    }

    fun todayWindow(now: Instant, zoneId: ZoneId): SyncWindow {
        val start = now.atZone(zoneId).toLocalDate().atStartOfDay(zoneId).toInstant()
        return SyncWindow(start = start, end = now)
    }

    private fun startOfDaysAgo(now: Instant, zoneId: ZoneId, daysAgo: Long): Instant {
        return now.atZone(zoneId).toLocalDate().minusDays(daysAgo).atStartOfDay(zoneId).toInstant()
    }
}
