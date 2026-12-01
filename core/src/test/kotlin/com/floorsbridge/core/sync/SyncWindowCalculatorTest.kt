package com.floorsbridge.core.sync

import com.floorsbridge.core.model.SyncTrigger
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.temporal.ChronoUnit
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class SyncWindowCalculatorTest {
    private val berlin = ZoneId.of("Europe/Berlin")
    private val now = Instant.parse("2026-12-01T14:23:45Z")

    @Test
    fun `first run auto or manual uses 7 day window starting at local midnight 6 days ago`() {
        val expectedStart = LocalDate.of(2026, 11, 25).atStartOfDay(berlin).toInstant()

        val autoWindow = SyncWindowCalculator.compute(
            trigger = SyncTrigger.AUTO,
            hasCompletedInitialSync = false,
            now = now,
            zoneId = berlin,
        )
        val manualWindow = SyncWindowCalculator.compute(
            trigger = SyncTrigger.MANUAL,
            hasCompletedInitialSync = false,
            now = now,
            zoneId = berlin,
        )

        assertEquals(SyncWindow(expectedStart, now), autoWindow)
        assertEquals(SyncWindow(expectedStart, now), manualWindow)
    }

    @Test
    fun `routine sync uses 48 hour lookback aligned to start of hour`() {
        val expectedStart = now.minus(Duration.ofHours(48)).truncatedTo(ChronoUnit.HOURS)

        val autoWindow = SyncWindowCalculator.compute(
            trigger = SyncTrigger.AUTO,
            hasCompletedInitialSync = true,
            now = now,
            zoneId = berlin,
        )
        val manualWindow = SyncWindowCalculator.compute(
            trigger = SyncTrigger.MANUAL,
            hasCompletedInitialSync = true,
            now = now,
            zoneId = berlin,
        )

        assertEquals(SyncWindow(expectedStart, now), autoWindow)
        assertEquals(SyncWindow(expectedStart, now), manualWindow)
    }

    @Test
    fun `backfill 7d and 30d honor explicit local day boundaries`() {
        val expected7dStart = LocalDate.of(2026, 11, 25).atStartOfDay(berlin).toInstant()
        val expected30dStart = LocalDate.of(2026, 11, 2).atStartOfDay(berlin).toInstant()

        val window7d = SyncWindowCalculator.compute(
            trigger = SyncTrigger.BACKFILL_7D,
            hasCompletedInitialSync = true,
            now = now,
            zoneId = berlin,
        )
        val window30d = SyncWindowCalculator.compute(
            trigger = SyncTrigger.BACKFILL_30D,
            hasCompletedInitialSync = true,
            now = now,
            zoneId = berlin,
        )

        assertEquals(SyncWindow(expected7dStart, now), window7d)
        assertEquals(SyncWindow(expected30dStart, now), window30d)
    }

    @Test
    fun `todayWindow starts at local midnight`() {
        val expectedStart = LocalDate.of(2026, 12, 1).atStartOfDay(berlin).toInstant()
        assertEquals(SyncWindow(expectedStart, now), SyncWindowCalculator.todayWindow(now, berlin))
    }
}
