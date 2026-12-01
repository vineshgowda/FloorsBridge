package com.floorsbridge.app.data

import androidx.health.connect.client.records.metadata.Metadata
import com.floorsbridge.core.model.HealthConnectFloorsRecord
import java.time.Instant
import java.time.ZoneOffset
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class HealthConnectRecordConverterTest {

    @Test
    fun `converts domain record to Health Connect FloorsClimbedRecord with unknownRecordingMethod metadata`() {
        val start = Instant.parse("2026-12-01T13:00:00Z")
        val end = Instant.parse("2026-12-01T14:00:00Z")
        val domain = HealthConnectFloorsRecord(
            startTime = start,
            endTime = end,
            startZoneOffset = ZoneOffset.ofHours(1),
            endZoneOffset = ZoneOffset.ofHours(1),
            floors = 6.0,
            clientRecordId = "floors_hour_498925",
            clientRecordVersion = 1796135400000L,
        )

        val sdkRecord = HealthConnectRecordConverter.toSdkRecord(domain)

        assertEquals(start, sdkRecord.startTime)
        assertEquals(end, sdkRecord.endTime)
        assertEquals(ZoneOffset.ofHours(1), sdkRecord.startZoneOffset)
        assertEquals(ZoneOffset.ofHours(1), sdkRecord.endZoneOffset)
        assertEquals(6.0, sdkRecord.floors)
        assertEquals(Metadata.RECORDING_METHOD_UNKNOWN, sdkRecord.metadata.recordingMethod)
        assertEquals("floors_hour_498925", sdkRecord.metadata.clientRecordId)
        assertEquals(1796135400000L, sdkRecord.metadata.clientRecordVersion)
    }
}
