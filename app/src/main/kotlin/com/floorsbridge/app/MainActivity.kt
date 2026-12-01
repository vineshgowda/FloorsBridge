package com.floorsbridge.app

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.viewModels
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.health.connect.client.HealthConnectClient
import androidx.health.connect.client.PermissionController
import androidx.lifecycle.lifecycleScope
import com.floorsbridge.app.ui.DashboardScreen
import com.floorsbridge.app.ui.FloorsBridgeViewModel
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {

    private val appContainer by lazy { (application as FloorsBridgeApplication).container }
    private val viewModel: FloorsBridgeViewModel by viewModels {
        FloorsBridgeViewModel.Factory(appContainer)
    }

    private val healthConnectPermissionLauncher = registerForActivityResult(
        PermissionController.createRequestPermissionResultContract(),
    ) {
        viewModel.refreshPermissions()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            MaterialTheme {
                val state by viewModel.uiState.collectAsState()
                DashboardScreen(
                    state = state,
                    onRequestSamsungPermission = {
                        lifecycleScope.launch {
                            appContainer.samsungHealthGateway.requestReadPermission(this@MainActivity)
                            viewModel.refreshPermissions()
                        }
                    },
                    onRequestHealthConnectPermission = {
                        healthConnectPermissionLauncher.launch(
                            appContainer.healthConnectGateway.requiredPermissions(),
                        )
                    },
                    onOpenHealthConnectSettings = { openHealthConnectSettings() },
                    onOpenBatterySettings = { openAppBatterySettings() },
                    onSyncNow = viewModel::syncNow,
                    onBackfill7d = viewModel::backfill7Days,
                    onBackfill30d = viewModel::backfill30Days,
                    onAutoSyncToggled = viewModel::onAutoSyncToggled,
                    onIntervalSelected = viewModel::onIntervalSelected,
                )
            }
        }
    }

    override fun onResume() {
        super.onResume()
        viewModel.refreshPermissions()
    }

    private fun openHealthConnectSettings() {
        val intent = Intent(HealthConnectClient.ACTION_HEALTH_CONNECT_SETTINGS)
        runCatching { startActivity(intent) }
    }

    private fun openAppBatterySettings() {
        val intent = Intent(
            Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
            Uri.fromParts("package", packageName, null),
        )
        runCatching { startActivity(intent) }
    }
}
