package com.floorsbridge.app.data

import android.content.Context
import android.os.Build
import androidx.health.connect.client.HealthConnectClient
import androidx.health.connect.client.permission.HealthPermission
import androidx.health.connect.client.records.FloorsClimbedRecord
import androidx.health.connect.client.records.metadata.Device
import androidx.health.connect.client.records.metadata.Metadata
import com.floorsbridge.core.model.HealthConnectFloorsRecord
import com.floorsbridge.core.model.SyncFailureKind
import com.floorsbridge.core.ports.HealthConnectFloorsSink
import com.floorsbridge.core.ports.SyncSourceException
import kotlinx.coroutines.CancellationException

object HealthConnectRecordConverter {
    fun toSdkRecord(
        record: HealthConnectFloorsRecord,
        manufacturer: String = Build.MANUFACTURER ?: "Samsung",
        model: String = Build.MODEL ?: "Android",
    ): FloorsClimbedRecord {
        return FloorsClimbedRecord(
            startTime = record.startTime,
            startZoneOffset = record.startZoneOffset,
            endTime = record.endTime,
            endZoneOffset = record.endZoneOffset,
            floors = record.floors,
            metadata = Metadata.autoRecorded(
                device = Device(
                    type = Device.TYPE_PHONE,
                    manufacturer = manufacturer,
                    model = model,
                ),
                clientRecordId = record.clientRecordId,
                clientRecordVersion = record.clientRecordVersion,
            ),
        )
    }
}

interface HealthConnectGateway : HealthConnectFloorsSink {
    fun isAvailable(): Boolean
    suspend fun hasWritePermission(): Boolean
    fun requiredPermissions(): Set<String>
}

class HealthConnectFloorsSinkImpl(
    private val context: Context,
) : HealthConnectGateway {

    private val writePermission: String =
        HealthPermission.getWritePermission(FloorsClimbedRecord::class)

    override fun requiredPermissions(): Set<String> = setOf(writePermission)

    override fun isAvailable(): Boolean {
        return HealthConnectClient.getSdkStatus(context) == HealthConnectClient.SDK_AVAILABLE
    }

    override suspend fun hasWritePermission(): Boolean {
        if (!isAvailable()) return false
        return try {
            val client = HealthConnectClient.getOrCreate(context)
            writePermission in client.permissionController.getGrantedPermissions()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Throwable) {
            false
        }
    }

    override suspend fun upsertFloors(records: List<HealthConnectFloorsRecord>) {
        if (records.isEmpty()) return
        if (!isAvailable()) {
            throw SyncSourceException(
                kind = SyncFailureKind.HEALTH_CONNECT_UNAVAILABLE,
                message = "Health Connect is not available on this device.",
            )
        }
        try {
            val client = HealthConnectClient.getOrCreate(context)
            val sdkRecords = records.map { HealthConnectRecordConverter.toSdkRecord(it) }
            client.insertRecords(sdkRecords)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (security: SecurityException) {
            throw SyncSourceException(
                kind = SyncFailureKind.HEALTH_CONNECT_PERMISSION_DENIED,
                message = "Grant Health Connect write permission for Floors climbed.",
                cause = security,
            )
        } catch (error: SyncSourceException) {
            throw error
        } catch (unexpected: Throwable) {
            throw SyncSourceException(
                kind = SyncFailureKind.TRANSIENT,
                message = "Health Connect write failed: ${unexpected.message ?: unexpected::class.simpleName}",
                cause = unexpected,
            )
        }
    }
}
