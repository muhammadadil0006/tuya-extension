package com.powerwatch.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.powerwatch.data.DeviceEntity
import com.powerwatch.data.Ingest
import com.powerwatch.util.Format
import java.time.ZoneId

@Composable
fun HomeScreen(vm: AppViewModel, onAdd: () -> Unit, onOpen: (String) -> Unit, onSettings: () -> Unit, onEvents: () -> Unit) {
    val devices by vm.devices.collectAsStateWithLifecycle()
    val enabled by vm.settings.pollerEnabled.collectAsState()
    val interval by vm.settings.intervalSec.collectAsState()
    val live by vm.live.collectAsStateWithLifecycle()

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        floatingActionButton = {
            FloatingActionButton(onClick = onAdd, containerColor = MaterialTheme.colorScheme.primary) {
                Icon(Icons.Filled.Add, contentDescription = "Add device")
            }
        },
    ) { pad ->
        LazyColumn(
            Modifier.fillMaxSize().padding(pad).statusBarsPadding().padding(horizontal = 16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            item {
                Row(Modifier.fillMaxWidth().padding(top = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text("PowerWatch", style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                    IconButton(onClick = onEvents) { Icon(Icons.Filled.Notifications, contentDescription = "Notifications") }
                    IconButton(onClick = onSettings) { Icon(Icons.Filled.Settings, contentDescription = "Settings") }
                }
            }
            item {
                Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer)) {
                    Row(Modifier.fillMaxWidth().padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text("Live monitoring", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                            Text(
                                if (enabled) "On · reading every ${interval}s · notification shows current power"
                                else "Off · nothing is being recorded",
                                style = MaterialTheme.typography.bodySmall,
                            )
                        }
                        Switch(checked = enabled, onCheckedChange = { vm.setPoller(it) })
                    }
                }
            }
            if (devices.isEmpty()) {
                item {
                    Column(Modifier.fillMaxWidth().padding(vertical = 48.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                        Text("No devices yet", style = MaterialTheme.typography.titleMedium)
                        Spacer(Modifier.height(4.dp))
                        Text("Tap + to add your first Tuya / Smart Life energy meter.", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
            items(devices, key = { it.id }) { d -> DeviceCard(vm, d, live[d.id], onOpen) }
            item { Spacer(Modifier.height(88.dp)) }
        }
    }
}

@Composable
private fun DeviceCard(vm: AppViewModel, d: DeviceEntity, live: com.powerwatch.data.DeviceLive?, onOpen: (String) -> Unit) {
    val day = Ingest.dayKey(System.currentTimeMillis(), ZoneId.systemDefault())
    val today by vm.repo.today(d.id, day).collectAsStateWithLifecycle(null)
    Card(
        Modifier.fillMaxWidth().clickable { onOpen(d.id) },
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
    ) {
        Column(Modifier.padding(16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(d.name, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                StatusDot(live, d.enabled)
            }
            Spacer(Modifier.height(8.dp))
            Text(Format.power(live?.sample?.powerW), fontSize = 40.sp, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary)
            Spacer(Modifier.height(4.dp))
            Text(
                listOf(Format.amps(live?.sample?.currentA), Format.volts(live?.sample?.voltageV), "Today ${Format.kwh(today?.kwh)}").joinToString("  ·  "),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            live?.error?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = Warn, modifier = Modifier.padding(top = 6.dp)) }
        }
    }
}

@Composable
fun StatusDot(live: com.powerwatch.data.DeviceLive?, enabled: Boolean) {
    val (label, color) = when {
        !enabled -> "Paused" to MaterialTheme.colorScheme.onSurfaceVariant
        live == null || live.lastOkTs == null -> "Waiting" to MaterialTheme.colorScheme.onSurfaceVariant
        live.error != null -> "Offline" to Warn
        else -> "Online" to MaterialTheme.colorScheme.primary
    }
    Text(label, style = MaterialTheme.typography.labelMedium, color = color, fontWeight = FontWeight.SemiBold)
}
