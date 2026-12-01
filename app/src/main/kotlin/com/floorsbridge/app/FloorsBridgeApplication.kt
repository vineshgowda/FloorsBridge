package com.floorsbridge.app

import android.app.Application
import com.floorsbridge.app.di.AppContainer
import com.floorsbridge.app.work.SyncUseCaseProvider
import com.floorsbridge.core.sync.SyncFloorsUseCase

class FloorsBridgeApplication : Application(), SyncUseCaseProvider {
    lateinit var container: AppContainer
        private set

    override val syncFloorsUseCase: SyncFloorsUseCase
        get() = container.syncFloorsUseCase

    override fun onCreate() {
        super.onCreate()
        container = AppContainer(this)
    }
}
