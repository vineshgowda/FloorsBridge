package com.floorsbridge.core.sync

import com.floorsbridge.core.model.HealthConnectFloorsRecord
import com.floorsbridge.core.model.HourlyFloorsBucket
import java.time.Instant
import java.time.ZoneId

object BucketMapper {
    const val MAX_BATCH_SIZE: Int = 200

    fun clientRecordIdFor(startTime: Instant): String {
        val epochHour = Math.floorDiv(startTime.epochSecond, 3600L)
        return "floors_hour_$epochHour"
    }

    fun mapBuckets(
        buckets: List<HourlyFloorsBucket>,
        now: Instant,
        zoneId: ZoneId,
        version: Long,
    ): List<HealthConnectFloorsRecord> {
        val rules = zoneId.rules
        return buckets.mapNotNull { bucket ->
            if (!bucket.floors.isFinite() || bucket.floors <= 0.0) {
                return@mapNotNull null
            }
            val clampedEnd = if (bucket.endTime.isAfter(now)) now else bucket.endTime
            if (!clampedEnd.isAfter(bucket.startTime)) {
                return@mapNotNull null
            }
            HealthConnectFloorsRecord(
                startTime = bucket.startTime,
                endTime = clampedEnd,
                startZoneOffset = rules.getOffset(bucket.startTime),
                endZoneOffset = rules.getOffset(clampedEnd),
                floors = bucket.floors,
                clientRecordId = clientRecordIdFor(bucket.startTime),
                clientRecordVersion = version,
            )
        }
    }

    fun chunk(
        records: List<HealthConnectFloorsRecord>,
        batchSize: Int = MAX_BATCH_SIZE,
    ): List<List<HealthConnectFloorsRecord>> {
        require(batchSize > 0) { "batchSize must be positive" }
        return records.chunked(batchSize)
    }
}
