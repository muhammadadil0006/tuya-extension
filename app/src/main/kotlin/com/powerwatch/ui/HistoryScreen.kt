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
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.powerwatch.data.MonthTotal
import com.powerwatch.util.Format

@Composable
fun HistoryScreen(vm: AppViewModel, id: String, onBack: () -> Unit) {
    val months by remember(id) { vm.repo.monthTotals(id) }.collectAsStateWithLifecycle(emptyList())
    val tracked by remember(id) { vm.repo.trackedTotal(id) }.collectAsStateWithLifecycle(0.0)
    var expanded by remember { mutableStateOf<String?>(null) }
    val maxKwh = months.maxOfOrNull { it.kwh }?.coerceAtLeast(0.01) ?: 1.0

    Column(Modifier.fillMaxSize().statusBarsPadding().padding(horizontal = 16.dp)) {
        ScreenHeader("History", onBack)
        Text(
            "Recorded on this phone: ${Format.kwh(tracked)} in total. Usage is taken from the device's own energy counter, so periods when the app was closed are added to the day the app next connected.",
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(bottom = 12.dp),
        )
        if (months.isEmpty()) {
            Text("Nothing recorded yet. Turn on live monitoring and come back later.", style = MaterialTheme.typography.bodyMedium)
        }
        LazyColumn(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            items(months, key = { it.month }) { m ->
                MonthRow(vm, id, m, maxKwh, expanded == m.month) { expanded = if (expanded == m.month) null else m.month }
            }
            item { Spacer(Modifier.height(32.dp)) }
        }
    }
}

@Composable
private fun MonthRow(vm: AppViewModel, id: String, m: MonthTotal, maxKwh: Double, open: Boolean, toggle: () -> Unit) {
    Card(Modifier.fillMaxWidth().clickable { toggle() }, colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)) {
        Column(Modifier.padding(16.dp)) {
            Row {
                Text(Format.month(m.month), fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                Text(Format.kwh(m.kwh), fontWeight = FontWeight.Bold)
            }
            Spacer(Modifier.height(8.dp))
            ValueBar((m.kwh / maxKwh).toFloat())
            Text("Peak ${Format.power(m.peakW)}", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 6.dp))
            if (open) {
                val days by remember(id, m.month) { vm.repo.monthDays(id, m.month) }.collectAsStateWithLifecycle(emptyList())
                Spacer(Modifier.height(8.dp))
                days.forEach { d ->
                    Row(Modifier.fillMaxWidth().padding(vertical = 2.dp)) {
                        Text(d.day.takeLast(2), style = MaterialTheme.typography.bodySmall, modifier = Modifier.weight(1f))
                        Text("${Format.kwh(d.kwh)}  ·  peak ${Format.power(d.peakW)}", style = MaterialTheme.typography.bodySmall)
                    }
                }
            }
        }
    }
}
