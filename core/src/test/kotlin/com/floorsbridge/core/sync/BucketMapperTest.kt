package com.floorsbridge.core.sync

import com.floorsbridge.core.model.HourlyFloorsBucket
import java.time.Instant
import java.time.ZoneId
import java.time.ZoneOffset
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotEquals
import org.junit.jupiter.api.Test

class BucketMapperTest {
    private val berlin = ZoneId.of("Europe/Berlin")

    @Test
    fun `maps positive bucket with UTC epoch hour clientRecordId and version`() {
        val start = Instant.parse("2026-12-01T13:00:00Z")
        val end = Instant.parse("2026-12-01T14:00:00Z")
        val now = Instant.parse("2026-12-01T14:30:00Z")
        val version = 1796135400000L

        val records = BucketMapper.mapBuckets(
            buckets = listOf(HourlyFloorsBucket(start, end, 4.0)),
            now = now,
            zoneId = berlin,
            version = version,
        )

        assertEquals(1, records.size)
        val record = records.single()
        assertEquals(start, record.startTime)
        assertEquals(end, record.endTime)
        assertEquals(ZoneOffset.ofHours(1), record.startZoneOffset)
        assertEquals(ZoneOffset.ofHours(1), record.endZoneOffset)
        assertEquals(4.0, record.floors)
        assertEquals("floors_hour_${start.epochSecond / 3600}", record.clientRecordId)
        assertEquals(version, record.clientRecordVersion)
    }

    @Test
    fun `dst fall back repeated local hour produces distinct clientRecordIds and offsets`() {
        // Europe/Berlin 2026-10-25: 02:00 occurs twice (UTC 00:00 at +02:00, UTC 01:00 at +01:00)
        val first0200 = Instant.parse("2026-10-25T00:00:00Z")
        val second0200 = Instant.parse("2026-10-25T01:00:00Z")
        val third0300 = Instant.parse("2026-10-25T02:00:00Z")
        val now = Instant.parse("2026-10-25T05:00:00Z")

        val records = BucketMapper.mapBuckets(
            buckets = listOf(
                HourlyFloorsBucket(first0200, second0200, 2.0),
                HourlyFloorsBucket(second0200, third0300, 3.0),
            ),
            now = now,
            zoneId = berlin,
            version = 100L,
        )

        assertEquals(2, records.size)
        assertNotEquals(records[0].clientRecordId, records[1].clientRecordId)
        assertEquals(ZoneOffset.ofHours(2), records[0].startZoneOffset)
        assertEquals(ZoneOffset.ofHours(1), records[0].endZoneOffset)
        assertEquals(ZoneOffset.ofHours(1), records[1].startZoneOffset)
        assertEquals(ZoneOffset.ofHours(1), records[1].endZoneOffset)
    }

    @Test
    fun `clamps future endTime to now and drops zero or negative duration buckets`() {
        val now = Instant.parse("2026-12-01T14:23:00Z")
        val currentHour = HourlyFloorsBucket(
            startTime = Instant.parse("2026-12-01T14:00:00Z"),
            endTime = Instant.parse("2026-12-01T15:00:00Z"),
            floors = 5.0,
        )
        val zeroDuration = HourlyFloorsBucket(
            startTime = now,
            endTime = Instant.parse("2026-12-01T15:00:00Z"),
            floors = 2.0,
        )
        val entirelyFuture = HourlyFloorsBucket(
            startTime = Instant.parse("2026-12-01T15:00:00Z"),
            endTime = Instant.parse("2026-12-01T16:00:00Z"),
            floors = 1.0,
        )

        val records = BucketMapper.mapBuckets(
            buckets = listOf(currentHour, zeroDuration, entirelyFuture),
            now = now,
            zoneId = berlin,
            version = 200L,
        )

        assertEquals(1, records.size)
        assertEquals(Instant.parse("2026-12-01T14:00:00Z"), records.single().startTime)
        assertEquals(now, records.single().endTime)
    }

    @Test
    fun `filters zero negative and non finite floor values while keeping positive values`() {
        val now = Instant.parse("2026-12-01T20:00:00Z")
        val base = Instant.parse("2026-12-01T10:00:00Z")
        fun bucket(offsetHours: Long, floors: Double) = HourlyFloorsBucket(
            startTime = base.plusSeconds(offsetHours * 3600),
            endTime = base.plusSeconds((offsetHours + 1) * 3600),
            floors = floors,
        )

        val records = BucketMapper.mapBuckets(
            buckets = listOf(
                bucket(0, 0.0),
                bucket(1, -2.0),
                bucket(2, Double.NaN),
                bucket(3, Double.POSITIVE_INFINITY),
                bucket(4, 0.5),
                bucket(5, 3.0),
            ),
            now = now,
            zoneId = berlin,
            version = 300L,
        )

        assertEquals(listOf(0.5, 3.0), records.map { it.floors })
    }

    @Test
    fun `chunks records into batches of 200`() {
        val base = Instant.parse("2026-11-01T00:00:00Z")
        val now = Instant.parse("2026-12-01T00:00:00Z")
        val buckets = (0 until 450).map { i ->
            HourlyFloorsBucket(
                startTime = base.plusSeconds(i * 3600L),
                endTime = base.plusSeconds((i + 1) * 3600L),
                floors = 1.0,
            )
        }
        val records = BucketMapper.mapBuckets(buckets, now, berlin, version = 1L)
        val chunks = BucketMapper.chunk(records)

        assertEquals(listOf(200, 200, 50), chunks.map { it.size })
    }
}
