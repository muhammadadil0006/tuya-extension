package com.powerwatch.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TimePicker
import androidx.compose.material3.rememberTimePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.powerwatch.R
import com.powerwatch.data.CycleUsage
import com.powerwatch.data.DeviceEntity
import com.powerwatch.data.MeterEntity
import com.powerwatch.data.MeterUsage
import com.powerwatch.data.UnitLevel
import com.powerwatch.util.Format
import java.time.LocalDateTime

/** The current cycle of every electricity meter. Tapping one opens [MeterScreen]. */
@Composable
fun MetersCard(vm: AppViewModel, device: DeviceEntity, now: LocalDateTime, onMeter: (Int) -> Unit) {
    val saved by remember(device.id) { vm.repo.meters(device.id) }.collectAsStateWithLifecycle(emptyList())
    val today = now.toLocalDate()
    val days by remember(device.id, today) { vm.repo.daysBetween(device.id, MeterUsage.BEGINNING, today.toString()) }.collectAsStateWithLifecycle(emptyList())
    val hours by remember(device.id, MeterUsage.splitDays(saved)) { vm.repo.switchDayHours(device.id, saved) }.collectAsStateWithLifecycle(emptyList())
    val usage = MeterUsage(device.meterCount, saved, days, hours, now)
    var editCount by remember { mutableStateOf(false) }

    Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)) {
        Column(Modifier.fillMaxWidth().padding(16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Meters", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                if (device.meterCount > 0) TextButton(onClick = { editCount = true }) { Text("${device.meterCount} meter${if (device.meterCount == 1) "" else "s"}") }
            }
            if (device.meterCount == 0) {
                Hint("See the units used on each of your electricity meters.")
                Button(onClick = { editCount = true }, modifier = Modifier.fillMaxWidth().padding(top = 8.dp)) { Text("Set up meters") }
            }
            (1..device.meterCount).forEach { n ->
                if (n > 1) HorizontalDivider()
                val meter = usage.meter(n, device.id)
                MeterRow(meter, usage, usage.current(meter)) { onMeter(n) }
            }
        }
    }

    if (editCount) {
        MeterCountDialog(
            current = device.meterCount,
            onSave = { vm.setMeterCount(device.id, it); editCount = false }, onDismiss = { editCount = false },
        )
    }
}

@Composable
private fun MeterRow(meter: MeterEntity, usage: MeterUsage, cycle: CycleUsage?, onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth().clickable(onClick = onClick).padding(vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
        Icon(painterResource(R.drawable.ic_meter), contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(32.dp))
        Column(Modifier.weight(1f).padding(start = 12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("Meter ${meter.meterNo}", fontWeight = FontWeight.SemiBold)
                    Hint(cycle?.let { "Cycle ${Format.range(it.from, it.until)}" } ?: "Tap to set its days")
                }
                if (cycle != null && cycle.daysElapsed > 0) Text(Format.units(cycle.kwh), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
            }
            if (cycle != null) {
                MeterStatus(meter, usage, cycle)
                if (cycle.daysElapsed > 0) UnitStatus(cycle.kwh, meter)
            }
        }
        Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = "Open Meter ${meter.meterNo}", tint = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

/** Whether the meter is supplying the house today, and when it is next switched on if not. */
@Composable
fun MeterStatus(meter: MeterEntity, usage: MeterUsage, cycle: CycleUsage) {
    val inUse = usage.inUse(meter)
    val text = when {
        inUse -> "In use now"
        else -> (if (cycle.daysElapsed == 0) "Not used in this cycle" else "Not in use now") +
            (usage.nextOn(meter)?.let { " · on again ${Format.moment(it)}" } ?: "")
    }
    Text(text, style = MaterialTheme.typography.bodySmall, color = if (inUse) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant)
}

/** Bar towards the unit limit with what is left, coloured once a threshold is reached. */
@Composable
fun UnitStatus(kwh: Double, meter: MeterEntity) {
    val level = MeterUsage.level(kwh, meter)
    val limit = meter.limitUnits
    val text = when {
        level == UnitLevel.LIMIT -> "Limit of $limit units reached"
        level == UnitLevel.ALARM -> "Past the ${meter.alarmUnits} unit alarm"
        level == UnitLevel.SOFT -> "Past the ${meter.softUnits} unit soft alarm"
        limit != null -> "${Format.units(limit - kwh)} left of $limit"
        else -> return
    }
    Column(Modifier.padding(top = 6.dp)) {
        if (limit != null) ValueBar((kwh / limit).toFloat().coerceIn(0f, 1f), color = if (level > UnitLevel.NONE) Warn else MaterialTheme.colorScheme.primary)
        Hint(text, if (level > UnitLevel.NONE) Warn else MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun MeterCountDialog(current: Int, onSave: (Int) -> Unit, onDismiss: () -> Unit) {
    var text by remember { mutableStateOf(if (current > 0) current.toString() else "") }
    val count = text.toIntOrNull()?.takeIf { it in 1..MeterUsage.MAX_METERS }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("How many meters do you have?") },
        text = {
            Column {
                OutlinedTextField(
                    value = text, onValueChange = { t -> text = t.filter { it.isDigit() }.take(2) },
                    label = { Text("Number of meters") }, supportingText = { Text("1 to ${MeterUsage.MAX_METERS}") },
                    isError = text.isNotEmpty() && count == null, singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                )
                if (count != null && count < current) Hint("This deletes the days and limits of the meters you are removing. Recorded usage is kept.", Warn)
            }
        },
        confirmButton = { TextButton(onClick = { count?.let(onSave) }, enabled = count != null) { Text("Save") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

@Composable
fun Hint(text: String, color: Color = MaterialTheme.colorScheme.onSurfaceVariant) = Text(text, style = MaterialTheme.typography.bodySmall, color = color)

/** Clock-face picker; [minute] and the result are minutes after midnight. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TimeDialog(title: String, minute: Int, onSave: (Int) -> Unit, onDismiss: () -> Unit) {
    val state = rememberTimePickerState(minute / 60, minute % 60)
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = { TimePicker(state) },
        confirmButton = { TextButton(onClick = { onSave(state.hour * 60 + state.minute) }) { Text("Save") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}
