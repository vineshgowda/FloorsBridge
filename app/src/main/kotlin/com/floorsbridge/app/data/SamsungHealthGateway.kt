package com.floorsbridge.app.data

import android.app.Activity
import com.floorsbridge.core.ports.SamsungFloorsSource

interface SamsungHealthGateway : SamsungFloorsSource {
    fun isSamsungHealthInstalled(): Boolean
    suspend fun hasReadPermission(): Boolean
    suspend fun requestReadPermission(activity: Activity): Boolean

    companion object {
        const val SAMSUNG_HEALTH_PACKAGE: String = "com.sec.android.app.shealth"
    }
}
