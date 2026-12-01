package com.floorsbridge.app.ui

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.floorsbridge.app.data.HealthConnectGateway
import com.floorsbridge.app.data.SamsungHealthGateway
import com.floorsbridge.app.data.SyncPreferencesRepository
import com.floorsbridge.app.di.AppContainer
import com.floorsbridge.app.work.SyncScheduler
import com.floorsbridge.core.model.SyncIntervalHours
import com.floorsbridge.core.model.SyncPreferencesState
import com.floorsbridge.core.model.SyncResult
import com.floorsbridge.core.model.SyncTrigger
import com.floorsbridge.core.ports.SyncSourceException
import com.floorsbridge.core.sync.SyncFloorsUseCase
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class SetupStatus(
    val samsungInstalled: Boolean = false,
    val samsungPermissionGranted: Boolean = false,
    val healthConnectAvailable: Boolean = false,
    val healthConnectPermissionGranted: Boolean = false,
) {
    val allReady: Boolean
        get() = samsungInstalled &&
            samsungPermissionGranted &&
            healthConnectAvailable &&
            healthConnectPermissionGranted
}

data class DashboardUiState(
    val setup: SetupStatus = SetupStatus(),
    val prefs: SyncPreferencesState = SyncPreferencesState(),
    val isSyncing: Boolean = false,
    val statusBanner: String? = null,
)

fun displayedTodayFloors(
    lastSuccessEpochMillis: Long?,
    lastTodayFloors: Double,
    today: LocalDate = LocalDate.now(),
    zoneId: ZoneId = ZoneId.systemDefault(),
): Double? {
    val lastEpoch = lastSuccessEpochMillis ?: return null
    val lastDate = Instant.ofEpochMilli(lastEpoch).atZone(zoneId).toLocalDate()
    return if (lastDate == today) lastTodayFloors else null
}

class FloorsBridgeViewModel(
    private val stateStore: SyncPreferencesRepository,
    private val samsungHealthGateway: SamsungHealthGateway,
    private val healthConnectGateway: HealthConnectGateway,
    private val syncScheduler: SyncScheduler,
    private val syncFloorsUseCase: SyncFloorsUseCase,
) : ViewModel() {

    private val _uiState = MutableStateFlow(DashboardUiState())
    val uiState: StateFlow<DashboardUiState> = _uiState.asStateFlow()

    private var scheduleInitialized = false

    init {
        viewModelScope.launch {
            stateStore.stateFlow.collect { prefs ->
                _uiState.update { it.copy(prefs = prefs) }
                if (!scheduleInitialized) {
                    scheduleInitialized = true
                    syncScheduler.applySchedule(prefs.autoSyncEnabled, prefs.interval)
                }
            }
        }
        refreshPermissions()
    }

    fun refreshPermissions() {
        viewModelScope.launch {
            val status = SetupStatus(
                samsungInstalled = samsungHealthGateway.isSamsungHealthInstalled(),
                samsungPermissionGranted = samsungHealthGateway.hasReadPermission(),
                healthConnectAvailable = healthConnectGateway.isAvailable(),
                healthConnectPermissionGranted = healthConnectGateway.hasWritePermission(),
            )
            _uiState.update { it.copy(setup = status) }
        }
    }

    fun syncNow() = runSync(SyncTrigger.MANUAL)

    fun backfill7Days() = runSync(SyncTrigger.BACKFILL_7D)

    fun backfill30Days() = runSync(SyncTrigger.BACKFILL_30D)

    fun onAutoSyncToggled(enabled: Boolean) {
        viewModelScope.launch {
            stateStore.setAutoSyncEnabled(enabled)
            val interval = _uiState.value.prefs.interval
            syncScheduler.applySchedule(enabled, interval)
        }
    }

    fun onIntervalSelected(interval: SyncIntervalHours) {
        viewModelScope.launch {
            stateStore.setInterval(interval)
            val enabled = _uiState.value.prefs.autoSyncEnabled
            syncScheduler.applySchedule(enabled, interval)
        }
    }

    fun requestSamsungPermission(requester: suspend () -> Boolean) {
        viewModelScope.launch {
            _uiState.update { it.copy(statusBanner = null) }
            try {
                val granted = requester()
                if (!granted) {
                    _uiState.update {
                        it.copy(statusBanner = "Samsung Health Floors Climbed permission was not granted.")
                    }
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: SyncSourceException) {
                _uiState.update { it.copy(statusBanner = error.message) }
            } catch (unexpected: Throwable) {
                _uiState.update {
                    it.copy(statusBanner = unexpected.message ?: "Samsung Health permission request failed.")
                }
            } finally {
                refreshPermissions()
            }
        }
    }

    fun dismissBanner() {
        _uiState.update { it.copy(statusBanner = null) }
    }

    private fun runSync(trigger: SyncTrigger) {
        viewModelScope.launch {
            _uiState.update { it.copy(isSyncing = true, statusBanner = null) }
            val result = syncFloorsUseCase.execute(trigger)
            val banner = when (result) {
                is SyncResult.Success ->
                    "Synced ${result.bucketsWritten} hourly buckets (${formatFloors(result.totalFloorsInWindow)} floors)"
                SyncResult.SkippedAlreadyRunning ->
                    "Sync already in progress"
                is SyncResult.Failure ->
                    result.message
            }
            _uiState.update { it.copy(isSyncing = false, statusBanner = banner) }
            refreshPermissions()
        }
    }

    private fun formatFloors(value: Double): String {
        return if (value % 1.0 == 0.0) value.toInt().toString() else "%.1f".format(value)
    }

    class Factory(private val container: AppContainer) : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T {
            return FloorsBridgeViewModel(
                stateStore = container.stateStore,
                samsungHealthGateway = container.samsungHealthGateway,
                healthConnectGateway = container.healthConnectGateway,
                syncScheduler = container.syncScheduler,
                syncFloorsUseCase = container.syncFloorsUseCase,
            ) as T
        }
    }
}
