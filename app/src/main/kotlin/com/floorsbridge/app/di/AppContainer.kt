package com.floorsbridge.app.di

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.preferencesDataStore
import androidx.work.WorkManager
import com.floorsbridge.app.data.DataStoreSyncStateStore
import com.floorsbridge.app.data.HealthConnectFloorsSinkImpl
import com.floorsbridge.app.data.HealthConnectGateway
import com.floorsbridge.app.data.PendingSamsungSdkGateway
import com.floorsbridge.app.data.SamsungHealthGateway
import com.floorsbridge.app.work.SyncScheduler
import com.floorsbridge.app.work.WorkManagerSyncScheduler
import com.floorsbridge.core.sync.SyncFloorsUseCase

private val Context.floorsBridgeDataStore: DataStore<Preferences> by preferencesDataStore(
    name = "floors_bridge_prefs",
)

class AppContainer(context: Context) {
    private val appContext = context.applicationContext

    val stateStore: DataStoreSyncStateStore = DataStoreSyncStateStore(appContext.floorsBridgeDataStore)
    val healthConnectGateway: HealthConnectGateway = HealthConnectFloorsSinkImpl(appContext)
    val samsungHealthGateway: SamsungHealthGateway = PendingSamsungSdkGateway(appContext)
    val syncScheduler: SyncScheduler = WorkManagerSyncScheduler(WorkManager.getInstance(appContext))

    val syncFloorsUseCase: SyncFloorsUseCase = SyncFloorsUseCase(
        samsungSource = samsungHealthGateway,
        healthConnectSink = healthConnectGateway,
        stateStore = stateStore,
    )
}
