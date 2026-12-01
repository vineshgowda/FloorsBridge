package com.floorsbridge.app.data

import com.floorsbridge.core.model.SyncFailureKind
import com.samsung.android.sdk.health.data.error.AuthorizationException
import com.samsung.android.sdk.health.data.error.ErrorCode
import com.samsung.android.sdk.health.data.error.HealthDataException
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class SamsungErrorMapperTest {

    @Test
    fun `maps ERR_ACCESS_CONTROL to DEVELOPER_MODE_DISABLED`() {
        val mapped = SamsungErrorMapper.map(AuthorizationException(ErrorCode.ERR_ACCESS_CONTROL, "Access denied"))
        assertEquals(SyncFailureKind.DEVELOPER_MODE_DISABLED, mapped.kind)
    }

    @Test
    fun `maps ERR_NO_USER_PERMISSION to SAMSUNG_PERMISSION_DENIED`() {
        val mapped = SamsungErrorMapper.map(AuthorizationException(ErrorCode.ERR_NO_USER_PERMISSION, "No perm"))
        assertEquals(SyncFailureKind.SAMSUNG_PERMISSION_DENIED, mapped.kind)
    }

    @Test
    fun `maps platform installation errors to SAMSUNG_NOT_INSTALLED`() {
        val mapped = SamsungErrorMapper.map(HealthDataException(ErrorCode.ERR_PLATFORM_NOT_INSTALLED, "Missing"))
        assertEquals(SyncFailureKind.SAMSUNG_NOT_INSTALLED, mapped.kind)
    }

    @Test
    fun `maps connection timeout and disconnect to TRANSIENT`() {
        val timeout = SamsungErrorMapper.map(HealthDataException(ErrorCode.ERR_CONNECTION_TIMEOUT, "Timeout"))
        val disconnected = SamsungErrorMapper.map(HealthDataException(ErrorCode.ERR_PLATFORM_DISCONNECTED, "Disconnected"))
        assertEquals(SyncFailureKind.TRANSIENT, timeout.kind)
        assertEquals(SyncFailureKind.TRANSIENT, disconnected.kind)
    }

    @Test
    fun `truncatedPaginationException classifies as TRANSIENT`() {
        val error = SamsungErrorMapper.truncatedPagination(maxPages = 200)
        assertEquals(SyncFailureKind.TRANSIENT, error.kind)
    }
}
