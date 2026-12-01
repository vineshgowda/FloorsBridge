package com.floorsbridge.app.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.floorsbridge.core.model.SyncIntervalHours
import com.floorsbridge.core.model.SyncLogEntry
import com.floorsbridge.core.model.SyncTrigger
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DashboardScreen(
    state: DashboardUiState,
    onRequestSamsungPermission: () -> Unit,
    onRequestHealthConnectPermission: () -> Unit,
    onOpenHealthConnectSettings: () -> Unit,
    onOpenBatterySettings: () -> Unit,
    onSyncNow: () -> Unit,
    onBackfill7d: () -> Unit,
    onBackfill30d: () -> Unit,
    onAutoSyncToggled: (Boolean) -> Unit,
    onIntervalSelected: (SyncIntervalHours) -> Unit,
) {
    Scaffold(
        topBar = {
            TopAppBar(title = { Text("FloorsBridge") })
        },
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .verticalScroll(rememberScrollState())
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            TodaySummaryCard(state)

            state.statusBanner?.let { banner ->
                Card(
                    colors = CardDefaults.cardColors(
                        containerColor = MaterialTheme.colorScheme.secondaryContainer,
                    ),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(
                        text = banner,
                        style = MaterialTheme.typography.bodyMedium,
                        modifier = Modifier.padding(12.dp),
                    )
                }
            }

            SetupPermissionsCard(
                setup = state.setup,
                onRequestSamsungPermission = onRequestSamsungPermission,
                onRequestHealthConnectPermission = onRequestHealthConnectPermission,
                onOpenHealthConnectSettings = onOpenHealthConnectSettings,
                onOpenBatterySettings = onOpenBatterySettings,
            )

            SyncControlsCard(
                state = state,
                onSyncNow = onSyncNow,
                onBackfill7d = onBackfill7d,
                onBackfill30d = onBackfill30d,
                onAutoSyncToggled = onAutoSyncToggled,
                onIntervalSelected = onIntervalSelected,
            )

            RecentSyncLogCard(logs = state.prefs.recentLogs)
        }
    }
}

@Composable
private fun TodaySummaryCard(state: DashboardUiState) {
    val latestError = state.prefs.recentLogs.firstOrNull()?.takeIf { !it.success }
    val statusLabel = when {
        !state.setup.allReady -> "Needs Setup"
        latestError != null -> "Error"
        state.prefs.lastSuccessEpochMillis != null -> "Synced"
        else -> "Ready"
    }

    Card(modifier = Modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text("Today's Floors", style = MaterialTheme.typography.titleMedium)
                Text(
                    text = statusLabel,
                    style = MaterialTheme.typography.labelLarge,
                    color = if (statusLabel == "Synced" || statusLabel == "Ready") {
                        MaterialTheme.colorScheme.primary
                    } else {
                        MaterialTheme.colorScheme.error
                    },
                )
            }
            val todayFloors = displayedTodayFloors(
                lastSuccessEpochMillis = state.prefs.lastSuccessEpochMillis,
                lastTodayFloors = state.prefs.lastTodayFloors,
            )
            Text(
                text = todayFloors?.let(::formatFloors) ?: "—",
                style = MaterialTheme.typography.displaySmall,
                fontWeight = FontWeight.Bold,
            )
            val lastSyncText = state.prefs.lastSuccessEpochMillis?.let {
                "Last synced: ${formatTimestamp(it)}"
            } ?: "Not synced yet"
            Text(
                text = lastSyncText,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun SetupPermissionsCard(
    setup: SetupStatus,
    onRequestSamsungPermission: () -> Unit,
    onRequestHealthConnectPermission: () -> Unit,
    onOpenHealthConnectSettings: () -> Unit,
    onOpenBatterySettings: () -> Unit,
) {
    var expanded by remember(setup.allReady) { mutableStateOf(!setup.allReady) }
    var showDevGuide by remember { mutableStateOf(false) }

    Card(modifier = Modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = if (setup.allReady) "Setup Complete" else "Setup & Permissions",
                    style = MaterialTheme.typography.titleMedium,
                )
                TextButton(onClick = { expanded = !expanded }) {
                    Text(if (expanded) "Hide" else "Show")
                }
            }

            if (expanded) {
                PermissionRow(
                    title = "Samsung Health App",
                    status = if (setup.samsungInstalled) "Installed" else "Not found",
                    actionLabel = if (showDevGuide) "Hide Dev Guide" else "Dev Mode Steps",
                    onAction = { showDevGuide = !showDevGuide },
                )

                if (showDevGuide) {
                    Text(
                        text = "1. Open Samsung Health → Settings → About Samsung Health\n" +
                            "2. Tap the Version line 10 times until Developer mode appears\n" +
                            "3. Open Developer mode and agree to the notice\n" +
                            "4. Toggle Developer Mode for Data Read ON",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }

                PermissionRow(
                    title = "Samsung Health Floors Read",
                    status = if (setup.samsungPermissionGranted) "Granted" else "Required",
                    actionLabel = if (setup.samsungPermissionGranted) "Granted" else "Grant",
                    actionEnabled = !setup.samsungPermissionGranted,
                    onAction = onRequestSamsungPermission,
                )

                PermissionRow(
                    title = "Health Connect Floors Write",
                    status = when {
                        !setup.healthConnectAvailable -> "Unavailable"
                        setup.healthConnectPermissionGranted -> "Granted"
                        else -> "Required"
                    },
                    actionLabel = if (setup.healthConnectPermissionGranted) "Granted" else "Grant",
                    actionEnabled = setup.healthConnectAvailable && !setup.healthConnectPermissionGranted,
                    onAction = onRequestHealthConnectPermission,
                )

                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = onOpenHealthConnectSettings) {
                        Text("Health Connect")
                    }
                    OutlinedButton(onClick = onOpenBatterySettings) {
                        Text("Battery Settings")
                    }
                }
            }
        }
    }
}

@Composable
private fun PermissionRow(
    title: String,
    status: String,
    actionLabel: String,
    actionEnabled: Boolean = true,
    onAction: () -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
            Text(status, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        OutlinedButton(onClick = onAction, enabled = actionEnabled) {
            Text(actionLabel)
        }
    }
}

@Composable
private fun SyncControlsCard(
    state: DashboardUiState,
    onSyncNow: () -> Unit,
    onBackfill7d: () -> Unit,
    onBackfill30d: () -> Unit,
    onAutoSyncToggled: (Boolean) -> Unit,
    onIntervalSelected: (SyncIntervalHours) -> Unit,
) {
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text("Sync Controls", style = MaterialTheme.typography.titleMedium)

            Button(
                onClick = onSyncNow,
                enabled = !state.isSyncing,
                modifier = Modifier.fillMaxWidth(),
            ) {
                if (state.isSyncing) {
                    CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
                    Spacer(Modifier.width(8.dp))
                    Text("Syncing...")
                } else {
                    Text("Sync Now")
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text("Auto-Sync in Background", style = MaterialTheme.typography.bodyMedium)
                Switch(
                    checked = state.prefs.autoSyncEnabled,
                    onCheckedChange = onAutoSyncToggled,
                )
            }

            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                SyncIntervalHours.entries.forEach { option ->
                    FilterChip(
                        selected = state.prefs.interval == option,
                        onClick = { onIntervalSelected(option) },
                        label = { Text("${option.hours}h") },
                    )
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                OutlinedButton(
                    onClick = onBackfill7d,
                    enabled = !state.isSyncing,
                    modifier = Modifier.weight(1f),
                ) {
                    Text("Backfill 7d")
                }
                OutlinedButton(
                    onClick = onBackfill30d,
                    enabled = !state.isSyncing,
                    modifier = Modifier.weight(1f),
                ) {
                    Text("Backfill 30d")
                }
            }
        }
    }
}

@Composable
private fun RecentSyncLogCard(logs: List<SyncLogEntry>) {
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text("Recent Sync Log", style = MaterialTheme.typography.titleMedium)
            if (logs.isEmpty()) {
                Text(
                    text = "No sync runs recorded yet.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            } else {
                logs.forEachIndexed { index, entry ->
                    if (index > 0) HorizontalDivider()
                    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Text(
                                text = "${formatTrigger(entry.trigger)} • ${if (entry.success) "OK" else "Failed"}",
                                style = MaterialTheme.typography.bodyMedium,
                                fontWeight = FontWeight.Medium,
                                color = if (entry.success) {
                                    MaterialTheme.colorScheme.onSurface
                                } else {
                                    MaterialTheme.colorScheme.error
                                },
                            )
                            Text(
                                text = formatTimestamp(entry.timestampEpochMillis),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        if (entry.success) {
                            Text(
                                text = "${entry.bucketsWritten} hourly buckets • ${formatFloors(entry.totalFloors)} floors",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        } else if (!entry.errorMessage.isNullOrBlank()) {
                            Text(
                                text = entry.errorMessage!!,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.error,
                            )
                        }
                    }
                    Spacer(Modifier.height(2.dp))
                }
            }
        }
    }
}

private val logTimeFormatter: DateTimeFormatter =
    DateTimeFormatter.ofPattern("MMM d, HH:mm").withZone(ZoneId.systemDefault())

private fun formatTimestamp(epochMillis: Long): String =
    logTimeFormatter.format(Instant.ofEpochMilli(epochMillis))

private fun formatFloors(value: Double): String =
    if (value % 1.0 == 0.0) value.toInt().toString() else "%.1f".format(value)

private fun formatTrigger(trigger: SyncTrigger): String = when (trigger) {
    SyncTrigger.AUTO -> "Auto"
    SyncTrigger.MANUAL -> "Manual"
    SyncTrigger.BACKFILL_7D -> "Backfill 7d"
    SyncTrigger.BACKFILL_30D -> "Backfill 30d"
}
