package com.floorsbridge.app

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp

class PermissionsRationaleActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            MaterialTheme {
                RationaleContent(onClose = { finish() })
            }
        }
    }
}

@Composable
private fun RationaleContent(onClose: () -> Unit) {
    Scaffold { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .padding(24.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Text(
                text = "Why FloorsBridge needs Health Connect access",
                style = MaterialTheme.typography.headlineSmall,
            )
            Text(
                text = "FloorsBridge only requests write access for Floors climbed. It reads your hourly floors-climbed totals from Samsung Health locally on this device and writes them to Health Connect so Google Health can display them. No data ever leaves your phone.",
                style = MaterialTheme.typography.bodyMedium,
            )
            Button(onClick = onClose) {
                Text("Close")
            }
        }
    }
}
