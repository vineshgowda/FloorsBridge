package com.floorsbridge.app.data

import android.app.Activity
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import com.floorsbridge.core.model.HourlyFloorsBucket
import com.floorsbridge.core.model.SyncFailureKind
import com.floorsbridge.core.ports.SamsungFloorsSource
import com.floorsbridge.core.ports.SyncSourceException
import java.time.Instant
import java.time.ZoneId

interface SamsungHealthGateway : SamsungFloorsSource {
    fun isSamsungHealthInstalled(): Boolean
    suspend fun hasReadPermission(): Boolean
    suspend fun requestReadPermission(activity: Activity): Boolean

    companion object {
        const val SAMSUNG_HEALTH_PACKAGE: String = "com.sec.android.app.shealth"
    }
}

class PendingSamsungSdkGateway(
    private val context: Context,
) : SamsungHealthGateway {

    override fun isSamsungHealthInstalled(): Boolean {
        return runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                context.packageManager.getPackageInfo(
                    SamsungHealthGateway.SAMSUNG_HEALTH_PACKAGE,
                    PackageManager.PackageInfoFlags.of(0),
                )
            } else {
                @Suppress("DEPRECATION")
                context.packageManager.getPackageInfo(SamsungHealthGateway.SAMSUNG_HEALTH_PACKAGE, 0)
            }
            true
        }.getOrDefault(false)
    }

    override suspend fun hasReadPermission(): Boolean = false

    override suspend fun requestReadPermission(activity: Activity): Boolean = false

    override suspend fun readHourlyTotals(
        windowStart: Instant,
        windowEnd: Instant,
        zoneId: ZoneId,
    ): List<HourlyFloorsBucket> {
        throw SyncSourceException(
            kind = SyncFailureKind.DEVELOPER_MODE_DISABLED,
            message = "Samsung Health Data SDK .aar not bundled yet. Add the SDK .aar to app/libs/ and rebuild.",
        )
    }
}
