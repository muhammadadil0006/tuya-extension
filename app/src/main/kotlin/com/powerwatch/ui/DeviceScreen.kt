package com.powerwatch.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.FilterChip
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.powerwatch.data.Ingest
import com.powerwatch.data.Insights
import com.powerwatch.data.Source
import com.powerwatch.util.Format
import kotlinx.coroutines.delay
import java.time.ZoneId

@Composable
fun ScreenHeader(title: String, onBack: () -> Unit) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back") }
        Text(title, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
    }
}

@Composable
fun DeviceScreen(vm: AppViewModel, id: String, onMeter: (Int) -> Unit, onHistory: () -> Unit, onShare: () -> Unit, onBack: () -> Unit) {
    val device by vm.repo.device(id).collectAsStateWithLifecycle(null)
    val live by vm.live.collectAsStateWithLifecycle()
    val interval by vm.settings.intervalSec.collectAsStateWithLifecycle()
    val now by produceState(System.currentTimeMillis()) { while (true) { delay(15_000); value = System.currentTimeMillis() } }
    val zone = ZoneId.systemDefault()
    val windowEnd = now - now % 15_000
    val windowStart = windowEnd - 60 * 60_000L

    val readings by remember(windowStart, id) { vm.repo.readingsSince(id, windowStart) }.collectAsStateWithLifecycle(emptyList())
    val todayKey = Ingest.dayKey(now, zone)
    val today by remember(id, todayKey) { vm.repo.today(id, todayKey) }.collectAsStateWithLifecycle(null)
    val monthDays by remember(id, todayKey.take(7)) { vm.repo.monthDays(id, todayKey.take(7)) }.collectAsStateWithLifecycle(emptyList())
    val monthFwd = monthDays.sumOf { it.kwh }
    val monthRev = monthDays.sumOf { it.reverseKwh }
    val monthPeak = monthDays.maxOfOrNull { it.peakW }

    var modeIdx by rememberSaveable { mutableIntStateOf(0) }
    var offset by rememberSaveable { mutableIntStateOf(0) }
    var selected by remember { mutableStateOf<Int?>(null) }
    val mode = GraphMode.entries[modeIdx]
    val window = GraphWindow.of(mode, offset, java.time.LocalDate.parse(todayKey))
    val hours by remember(id, window) { vm.repo.hoursBetween(id, window.startMs(zone), window.endMs(zone)) }.collectAsStateWithLifecycle(emptyList())
    val days by remember(id, window) { vm.repo.daysBetween(id, window.fromDay(), window.toDay()) }.collectAsStateWithLifecycle(emptyList())
    val bars = if (mode == GraphMode.DAY) GraphModel.hourBars(window.from, hours, zone) else GraphModel.dayBars(window, days)

    var confirmDelete by remember { mutableStateOf(false) }
    val d = device
    val l = live[id]
    val s = l?.sample

    Column(Modifier.fillMaxSize().statusBarsPadding().verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        ScreenHeader(d?.name ?: "Device", onBack)
        if (d == null) { Text("Device not found"); return@Column }

        Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)) {
            Column(Modifier.padding(16.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Current power", style = MaterialTheme.typography.labelLarge, modifier = Modifier.weight(1f))
                    StatusDot(l, d.enabled)
                }
                Text(Format.power(s?.powerW), fontSize = 52.sp, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary)
                l?.error?.let { Text(it, color = Warn, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(top = 6.dp)) }
            }
        }

        // Live breakdown
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            StatCard("Voltage", Format.volts(s?.voltageV), Modifier.weight(1f))
            StatCard("Current", Format.amps(s?.currentA), Modifier.weight(1f))
        }
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            StatCard("Power factor", Format.pf(s?.powerFactor), Modifier.weight(1f), note = "calculated")
            StatCard("Breaker", when (s?.switchOn) { true -> "ON"; false -> "OFF"; null -> "—" }, Modifier.weight(1f))
        }

        // Consumed totals
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            StatCard("Today", Format.kwh(today?.kwh), Modifier.weight(1f), note = "reverse ${Format.kwh(today?.reverseKwh ?: 0.0)}")
            StatCard("This month", Format.kwh(monthFwd), Modifier.weight(1f), note = "reverse ${Format.kwh(monthRev)} · peak ${Format.power(monthPeak)}")
        }

        MetersCard(vm, d, java.time.Instant.ofEpochMilli(now).atZone(zone).toLocalDateTime(), onMeter)

        Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)) {
            Column(Modifier.padding(16.dp)) {
                Text("Last hour (live)", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                Spacer(Modifier.height(8.dp))
                PowerChart(
                    points = readings.map { ChartPoint(it.ts, it.powerW) },
                    windowStart = windowStart, windowEnd = windowEnd,
                    gapMs = (interval * 2.5 * 1000).toLong().coerceAtLeast(60_000L),
                )
            }
        }

        // Usage graph: day / week / month with paging
        Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)) {
            Column(Modifier.padding(16.dp)) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    GraphMode.entries.forEach { m ->
                        FilterChip(selected = m == mode, onClick = { modeIdx = m.ordinal; offset = 0; selected = null }, label = { Text(m.label) })
                    }
                }
                Row(Modifier.fillMaxWidth().padding(top = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                    IconButton(onClick = { offset -= 1; selected = null }) { Icon(Icons.AutoMirrored.Filled.KeyboardArrowLeft, contentDescription = "Earlier") }
                    Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
                        Text(window.title, fontWeight = FontWeight.SemiBold)
                        Text("${Format.kwh(bars.sumOf { it.value })} used", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    IconButton(onClick = { offset += 1; selected = null }, enabled = window.canGoForward) { Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = "Later") }
                }
                BarChart(
                    bars = bars, selected = selected, onSelect = { selected = it },
                    labelEvery = when (mode) { GraphMode.DAY -> 3; GraphMode.WEEK -> 1; GraphMode.MONTH -> 5 },
                )
                if (bars.any { it.estimated }) {
                    Text("Pale dashed bars are estimated: the app wasn't live, so energy from the meter's counter is spread evenly over that time.", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 6.dp))
                }
            }
        }

        if (mode == GraphMode.WEEK) {
            val summary = Insights.summarize(hours.filter { it.source != Source.ESTIMATED }, days)
            Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("High usage this week", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                    if (summary.periods.isEmpty()) {
                        Text("Nothing stands out yet. High periods appear once there is a few days of hourly data.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    summary.periods.forEach { p ->
                        Text(GraphModel.periodText(p.startTs, p.endTs, zone), fontWeight = FontWeight.Medium)
                        Text("${Format.kwh(p.kwh)} · peak ${Format.power(p.peakW)}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    summary.busiestDay?.let {
                        Text("Busiest day: ${it.day} · ${Format.kwh(it.kwh)}", style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(top = 4.dp))
                    }
                    Text("A period is a run of hours using 1.5× the average hour or more. Estimated hours are left out.", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }

        val syncing by vm.syncing.collectAsStateWithLifecycle()
        val syncMsg by vm.syncMessage.collectAsStateWithLifecycle()
        Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("Fill in history", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                Text(
                    "Fetches the last 7 days up to yesterday from the Tuya cloud and fills hours this phone missed. Today stays live.",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Button(onClick = { vm.syncCloud(d) }, enabled = !syncing, modifier = Modifier.fillMaxWidth()) { Text(if (syncing) "Syncing…" else "Sync from Tuya cloud") }
                val last = vm.cloud.lastSync(d.id)
                (syncMsg ?: last?.let { "Last synced " + java.text.DateFormat.getDateTimeInstance(java.text.DateFormat.MEDIUM, java.text.DateFormat.SHORT).format(java.util.Date(it)) })
                    ?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary) }
            }
        }

        Button(onClick = onHistory, modifier = Modifier.fillMaxWidth()) { Text("Month-by-month history") }
        OutlinedButton(onClick = onShare, modifier = Modifier.fillMaxWidth()) { Text("Share with another phone (QR)") }

        Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("Record this device", fontWeight = FontWeight.SemiBold)
                        Text("Turn off to stop polling just this one.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    Switch(checked = d.enabled, onCheckedChange = { vm.setDeviceEnabled(d.id, it) })
                }
                Text("${d.ip} · protocol ${d.version} · id ${d.id}", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }

        val raw = l?.raw.orEmpty()
        if (raw.isNotEmpty()) {
            var show by remember { mutableStateOf(false) }
            TextButton(onClick = { show = !show }) { Text(if (show) "Hide raw data points" else "Show raw data points") }
            if (show) Text(raw.entries.sortedBy { it.key.toIntOrNull() ?: 0 }.joinToString("\n") { "${it.key} = ${it.value}" }, style = MaterialTheme.typography.bodySmall)
        }

        OutlinedButton(onClick = { confirmDelete = true }, modifier = Modifier.fillMaxWidth()) { Text("Remove device and its history", color = Warn) }
        Spacer(Modifier.height(32.dp))
    }

    if (confirmDelete) {
        AlertDialog(
            onDismissRequest = { confirmDelete = false },
            title = { Text("Remove ${d?.name}?") },
            text = { Text("This deletes the device and all of its recorded history from this phone. It does not touch the device itself.") },
            confirmButton = { TextButton(onClick = { confirmDelete = false; vm.remove(id); onBack() }) { Text("Remove", color = Warn) } },
            dismissButton = { TextButton(onClick = { confirmDelete = false }) { Text("Cancel") } },
        )
    }
}

@Composable
private fun StatCard(label: String, value: String, modifier: Modifier = Modifier, note: String? = null) {
    Card(modifier, colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)) {
        Column(Modifier.padding(16.dp)) {
            Text(label, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text(value, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
            note?.let { Text(it, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
        }
    }
}
