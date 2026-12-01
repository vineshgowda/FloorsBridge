package com.floorsbridge.app.data

import android.app.Activity
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import com.floorsbridge.core.model.HourlyFloorsBucket
import com.floorsbridge.core.model.SyncFailureKind
import com.floorsbridge.core.ports.SyncSourceException
import com.samsung.android.sdk.health.data.HealthDataService
import com.samsung.android.sdk.health.data.error.ErrorCode
import com.samsung.android.sdk.health.data.error.HealthDataException
import com.samsung.android.sdk.health.data.error.ResolvablePlatformException
import com.samsung.android.sdk.health.data.permission.AccessType
import com.samsung.android.sdk.health.data.permission.Permission
import com.samsung.android.sdk.health.data.request.DataType
import com.samsung.android.sdk.health.data.request.DataTypes
import com.samsung.android.sdk.health.data.request.LocalTimeFilter
import com.samsung.android.sdk.health.data.request.LocalTimeGroup
import com.samsung.android.sdk.health.data.request.LocalTimeGroupUnit
import com.samsung.android.sdk.health.data.request.Ordering
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneId
import kotlinx.coroutines.CancellationException

object SamsungErrorMapper {
    fun map(exception: HealthDataException): SyncSourceException {
        val code = exception.errorCode
        val detail = exception.errorMessage ?: exception.message ?: "Samsung Health error ($code)"
        return when (code) {
            ErrorCode.ERR_ACCESS_CONTROL -> SyncSourceException(
                kind = SyncFailureKind.DEVELOPER_MODE_DISABLED,
                message = "Enable Developer Mode for Data Read in Samsung Health (Settings → About Samsung Health → tap Version 10×).",
                cause = exception,
            )

            ErrorCode.ERR_NO_USER_PERMISSION -> SyncSourceException(
                kind = SyncFailureKind.SAMSUNG_PERMISSION_DENIED,
                message = "Grant Samsung Health Floors Climbed read permission.",
                cause = exception,
            )

            ErrorCode.ERR_PLATFORM_NOT_INSTALLED,
            ErrorCode.ERR_OLD_VERSION_PLATFORM,
            ErrorCode.ERR_PLATFORM_DISABLED,
            ErrorCode.ERR_PLATFORM_NOT_INITIALIZED,
            -> SyncSourceException(
                kind = SyncFailureKind.SAMSUNG_NOT_INSTALLED,
                message = "Samsung Health (v6.30.2+) must be installed and initialized: $detail",
                cause = exception,
            )

            ErrorCode.ERR_CONNECTION_FAIL,
            ErrorCode.ERR_INTERRUPTED,
            ErrorCode.ERR_CONNECTION_TIMEOUT,
            ErrorCode.ERR_PLATFORM_DISCONNECTED,
            -> SyncSourceException(
                kind = SyncFailureKind.TRANSIENT,
                message = "Temporary Samsung Health connection issue: $detail",
                cause = exception,
            )

            else -> SyncSourceException(
                kind = SyncFailureKind.UNKNOWN,
                message = "Samsung Health error ($code): $detail",
                cause = exception,
            )
        }
    }

    fun truncatedPagination(maxPages: Int): SyncSourceException {
        return SyncSourceException(
            kind = SyncFailureKind.TRANSIENT,
            message = "Samsung Health returned more than $maxPages pages; sync aborted to avoid partial data.",
        )
    }
}

class SamsungFloorsSourceImpl(
    private val context: Context,
) : SamsungHealthGateway {

    private val readPermission: Permission =
        Permission.of(DataTypes.FLOORS_CLIMBED, AccessType.READ)

    private val healthDataStore by lazy {
        HealthDataService.getStore(context.applicationContext)
    }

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

    override suspend fun hasReadPermission(): Boolean {
        if (!isSamsungHealthInstalled()) return false
        return try {
            val granted = healthDataStore.getGrantedPermissions(setOf(readPermission))
            readPermission in granted
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Throwable) {
            false
        }
    }

    override suspend fun requestReadPermission(activity: Activity): Boolean {
        if (!isSamsungHealthInstalled()) {
            throw SyncSourceException(
                kind = SyncFailureKind.SAMSUNG_NOT_INSTALLED,
                message = "Samsung Health is not installed on this device.",
            )
        }
        return try {
            val granted = healthDataStore.requestPermissions(setOf(readPermission), activity)
            readPermission in granted
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (resolvable: ResolvablePlatformException) {
            if (resolvable.hasResolution) {
                runCatching { resolvable.resolve(activity) }
                false
            } else {
                throw SamsungErrorMapper.map(resolvable)
            }
        } catch (sdkError: HealthDataException) {
            throw SamsungErrorMapper.map(sdkError)
        }
    }

    override suspend fun readHourlyTotals(
        windowStart: Instant,
        windowEnd: Instant,
        zoneId: ZoneId,
    ): List<HourlyFloorsBucket> {
        if (!isSamsungHealthInstalled()) {
            throw SyncSourceException(
                kind = SyncFailureKind.SAMSUNG_NOT_INSTALLED,
                message = "Samsung Health is not installed on this device.",
            )
        }
        val startLocal = LocalDateTime.ofInstant(windowStart, zoneId)
        val endLocal = LocalDateTime.ofInstant(windowEnd, zoneId)
        val timeFilter = LocalTimeFilter.of(startLocal, endLocal)
        val timeGroup = LocalTimeGroup.of(LocalTimeGroupUnit.HOURLY, 1)

        val buckets = mutableListOf<HourlyFloorsBucket>()
        var pageToken: String? = null
        var pagesFetched = 0

        try {
            while (true) {
                if (pagesFetched >= MAX_PAGES) {
                    throw SamsungErrorMapper.truncatedPagination(MAX_PAGES)
                }
                val builder = DataType.FloorsClimbedType.TOTAL.requestBuilder
                    .setLocalTimeFilterWithGroup(timeFilter, timeGroup)
                    .setPageSize(PAGE_SIZE)
                    .setOrdering(Ordering.ASC)
                if (!pageToken.isNullOrEmpty()) {
                    builder.setPageToken(pageToken)
                }
                val response = healthDataStore.aggregateData(builder.build())
                for (entry in response.dataList) {
                    val value = entry.value ?: continue
                    buckets += HourlyFloorsBucket(
                        startTime = entry.startTime,
                        endTime = entry.endTime,
                        floors = value.toDouble(),
                    )
                }
                pagesFetched++
                val nextToken = response.pageToken
                if (nextToken.isNullOrEmpty() || nextToken == pageToken) {
                    break
                }
                pageToken = nextToken
            }
            return buckets
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (sdkError: HealthDataException) {
            throw SamsungErrorMapper.map(sdkError)
        } catch (sourceError: SyncSourceException) {
            throw sourceError
        } catch (unexpected: Throwable) {
            throw SyncSourceException(
                kind = SyncFailureKind.TRANSIENT,
                message = "Failed reading Samsung Health floors: ${unexpected.message ?: unexpected::class.simpleName}",
                cause = unexpected,
            )
        }
    }

    companion object {
        private const val PAGE_SIZE = 200
        private const val MAX_PAGES = 200
    }
}
