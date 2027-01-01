package com.powerwatch.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.powerwatch.data.CycleUsage
import com.powerwatch.data.MeterEntity
import com.powerwatch.data.MeterUsage
import com.powerwatch.util.Format
import kotlinx.coroutines.delay
import java.time.LocalDate
import java.time.LocalDateTime

/** One electricity meter: its repeating days, its limits and the usage of every cycle. */
@Composable
fun MeterScreen(vm: AppViewModel, deviceId: String, meterNo: Int, onBack: () -> Unit) {
    val device by remember(deviceId) { vm.repo.device(deviceId) }.collectAsStateWithLifecycle(null)
    val saved by remember(deviceId) { vm.repo.meters(deviceId) }.collectAsStateWithLifecycle(emptyList())
    val now by produceState(LocalDateTime.now()) { while (true) { delay(15_000); value = LocalDateTime.now() } }
    val today = now.toLocalDate()
    val days by remember(deviceId, today) { vm.repo.daysBetween(deviceId, MeterUsage.BEGINNING, today.toString()) }.collectAsStateWithLifecycle(emptyList())
    val count = device?.meterCount ?: 0
    val hours by remember(deviceId, MeterUsage.splitDays(saved)) { vm.repo.switchDayHours(deviceId, saved) }.collectAsStateWithLifecycle(emptyList())
    val usage = MeterUsage(count, saved, days, hours, now)
    val meter = usage.meter(meterNo, deviceId)
    val cycles = usage.cycles(meter)
    var editDays by remember { mutableStateOf(false) }
    var editLimits by remember { mutableStateOf(false) }
    var open by rememberSaveable { mutableStateOf<String?>(null) }

    Column(Modifier.fillMaxSize().statusBarsPadding().verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        ScreenHeader("Meter $meterNo", onBack)
        if (device == null) return@Column

        cycles.firstOrNull()?.let { c ->
            Section {
                Hint("Current cycle")
                Text("${Format.day(c.from.toString())} – ${Format.day(c.until.toString())}", fontWeight = FontWeight.SemiBold)
                Text(Format.units(c.kwh), style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary)
                MeterStatus(meter, usage, c)
                UnitStatus(c.kwh, meter)
                usage.meterNumber(meter)?.let { Hint("Meter should now show about ${Format.units(it)}") }
            }
        }

        Section {
            SectionTitle("Every month", if (meter.cycleDay == null) "Set" else "Change") { editDays = true }
            DayRow("Switched on", meter.onDay, meter.onMinute)
            DayRow("Switched off", meter.offDay, meter.offMinute)
            DayRow("Meter reading", meter.readDay)
            if (count > 1 && meter.onDay == null) Hint("Set the days this meter is switched on and off to see its units.")
        }

        Section {
            SectionTitle("Limits and bill", "Change") { editLimits = true }
            InfoRow("Soft alarm", meter.softUnits?.let { "$it units" } ?: "Off")
            InfoRow("Alarm", meter.alarmUnits?.let { "$it units" } ?: "Off")
            InfoRow("Do not exceed", meter.limitUnits?.let { "$it units" } ?: "Off")
            meter.referenceId?.let { InfoRow("Reference ID", it) }
        }

        if (cycles.isNotEmpty()) {
            Section {
                Text("Cycles", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                cycles.forEachIndexed { i, c ->
                    if (i > 0) HorizontalDivider()
                    val key = c.from.toString()
                    CycleRow(c, current = i == 0, open = open == key) { open = if (open == key) null else key }
                }
                Hint("Tap a cycle to see each day. On a switch day, units are split at the switch time. 1 unit = 1 kWh.")
            }
        }
    }

    if (editDays) {
        DaysDialog(meter, usage, single = count == 1, onSave = { vm.saveMeters(*it.toTypedArray()); editDays = false }, onDismiss = { editDays = false })
    }
    if (editLimits) {
        LimitsDialog(meter, today, onSave = { vm.saveMeters(it); editLimits = false }, onDismiss = { editLimits = false })
    }
}

@Composable
private fun Section(content: @Composable () -> Unit) = Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)) {
    Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) { content() }
}

@Composable
private fun SectionTitle(title: String, action: String, onAction: () -> Unit) = Row(verticalAlignment = Alignment.CenterVertically) {
    Text(title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
    TextButton(onClick = onAction) { Text(action) }
}

@Composable
private fun InfoRow(label: String, value: String) = Row(Modifier.fillMaxWidth()) {
    Text(label, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.weight(1f))
    Text(value, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
}

@Composable
private fun DayRow(label: String, day: Int?, minute: Int? = null) =
    InfoRow(label, day?.let { Format.ordinal(it) + (minute?.let { m -> ", ${Format.time(m)}" } ?: "") } ?: "Not set")

@Composable
private fun CycleRow(c: CycleUsage, current: Boolean, open: Boolean, onClick: () -> Unit) {
    Column(Modifier.fillMaxWidth().clickable(onClick = onClick).padding(vertical = 8.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                "${Format.shortDay(c.from)} – ${Format.day(c.until.toString())}" + if (current) " (now)" else "",
                fontWeight = FontWeight.Medium, modifier = Modifier.weight(1f),
            )
            Text(Format.units(c.kwh), fontWeight = FontWeight.Bold)
        }
        if (c.inUse.isNotEmpty()) Hint("In use " + c.inUse.joinToString(" and ") { (a, b) -> Format.stretch(a, b) })
        if (c.daysRecorded < c.daysElapsed) Hint("Only ${c.daysRecorded} of ${c.daysElapsed} days recorded, so the real number is higher.", Warn)
        if (c.estimated) Hint("Part of this is estimated.")
        if (open) {
            if (c.days.isEmpty()) Hint("Nothing recorded in this cycle yet.")
            c.days.forEach { d ->
                Row(Modifier.fillMaxWidth().padding(vertical = 2.dp)) {
                    Text(Format.shortDay(LocalDate.parse(d.day)), style = MaterialTheme.typography.bodySmall, modifier = Modifier.weight(1f))
                    Text(Format.units(d.kwh), style = MaterialTheme.typography.bodySmall)
                }
            }
        }
    }
}

private enum class DayField(val label: String) { ON("Switched on"), OFF("Switched off"), READ("Meter reading") }

@Composable
private fun DaysDialog(initial: MeterEntity, usage: MeterUsage, single: Boolean, onSave: (List<MeterEntity>) -> Unit, onDismiss: () -> Unit) {
    var on by remember { mutableStateOf(initial.onDay) }
    var off by remember { mutableStateOf(initial.offDay) }
    var read by remember { mutableStateOf(initial.readDay) }
    var onMinute by remember { mutableStateOf(initial.onMinute) }
    var offMinute by remember { mutableStateOf(initial.offMinute) }
    var picking by remember { mutableStateOf<DayField?>(null) }
    var pickingTime by remember { mutableStateOf<DayField?>(null) }
    val edited = initial.copy(onDay = on, offDay = off, onMinute = onMinute, offMinute = offMinute, readDay = read)
    val other = usage.counterpart(edited)
    val error = when {
        (on == null) != (off == null) -> "Set both the switch-on and the switch-off day."
        on != null && on == off -> "The switch-on and switch-off days must differ."
        other == null -> usage.clash(edited)?.let { "Meter ${it.meterNo} is on from the ${Format.ordinal(it.onDay!!)} to the ${Format.ordinal(it.offDay!!)}. Two meters cannot be on together." }
        else -> null
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Meter ${initial.meterNo}: every month") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                DayField.entries.forEach { f ->
                    val value = when (f) { DayField.ON -> on; DayField.OFF -> off; DayField.READ -> read }
                    Column {
                        Hint(f.label)
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedButton(onClick = { picking = f }, modifier = Modifier.weight(1f)) { Text(value?.let { Format.ordinal(it) } ?: "Set day") }
                            if (f != DayField.READ) OutlinedButton(onClick = { pickingTime = f }, enabled = value != null, modifier = Modifier.weight(1f)) {
                                Text(Format.time(if (f == DayField.ON) onMinute else offMinute))
                            }
                        }
                    }
                }
                if (single) Hint("With one meter that is always on, set only the reading day.")
                if (error != null) Hint(error, Warn)
                else if (other != null) Hint("Meter ${other.meterNo} will be set to on ${Format.ordinal(other.onDay!!)} at ${Format.time(other.onMinute)}, off ${Format.ordinal(other.offDay!!)} at ${Format.time(other.offMinute)}, so one meter is always on.")
            }
        },
        confirmButton = { TextButton(onClick = { onSave(listOfNotNull(edited, other)) }, enabled = error == null) { Text("Save") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
    pickingTime?.let { f ->
        TimeDialog(
            "${f.label} at", if (f == DayField.ON) onMinute else offMinute,
            onSave = { if (f == DayField.ON) onMinute = it else offMinute = it; pickingTime = null }, onDismiss = { pickingTime = null },
        )
    }
    picking?.let { f ->
        val set: (Int?) -> Unit = {
            when (f) { DayField.ON -> on = it; DayField.OFF -> off = it; DayField.READ -> read = it }
            picking = null
        }
        DayOfMonthPicker(f.label, when (f) { DayField.ON -> on; DayField.OFF -> off; DayField.READ -> read }, set) { picking = null }
    }
}

@Composable
private fun DayOfMonthPicker(title: String, selected: Int?, onPick: (Int?) -> Unit, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("$title on day") },
        text = {
            Column {
                (1..31).chunked(7).forEach { week ->
                    Row(Modifier.fillMaxWidth()) {
                        week.forEach { d ->
                            val chosen = d == selected
                            Surface(
                                onClick = { onPick(d) }, shape = CircleShape, modifier = Modifier.weight(1f).aspectRatio(1f),
                                color = if (chosen) MaterialTheme.colorScheme.primary else Color.Transparent,
                                contentColor = if (chosen) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurface,
                            ) { Box(contentAlignment = Alignment.Center) { Text("$d") } }
                        }
                        repeat(7 - week.size) { Box(Modifier.weight(1f)) }
                    }
                }
                Hint("In shorter months, 29 to 31 mean the last day.")
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
        dismissButton = { if (selected != null) TextButton(onClick = { onPick(null) }) { Text("Clear") } },
    )
}

/** Everything here is optional: an empty threshold is simply off. */
@Composable
private fun LimitsDialog(initial: MeterEntity, today: LocalDate, onSave: (MeterEntity) -> Unit, onDismiss: () -> Unit) {
    val savedNumber = initial.readingUnits?.let { java.math.BigDecimal.valueOf(it).stripTrailingZeros().toPlainString() }.orEmpty()
    var soft by remember { mutableStateOf(initial.softUnits?.toString().orEmpty()) }
    var alarm by remember { mutableStateOf(initial.alarmUnits?.toString().orEmpty()) }
    var limit by remember { mutableStateOf(initial.limitUnits?.toString().orEmpty()) }
    var reference by remember { mutableStateOf(initial.referenceId.orEmpty()) }
    var number by remember { mutableStateOf(savedNumber) }
    // A number left as it was still belongs to the reading it was noted at.
    val numberDay = if (number == savedNumber && initial.readingDay != null) initial.readingDay
    else initial.readDay?.let { MeterUsage.cycleStart(it, today).toString() }
    val error = when {
        !MeterUsage.thresholdsInOrder(soft.toIntOrNull(), alarm.toIntOrNull(), limit.toIntOrNull()) -> "Use rising numbers: soft alarm, then alarm, then limit."
        number.isNotEmpty() && number.toDoubleOrNull() == null -> "The number on the meter is not a number."
        else -> null
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Meter ${initial.meterNo}") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                UnitsField("Soft alarm at (units)", soft) { soft = it }
                UnitsField("Alarm at (units)", alarm) { alarm = it }
                UnitsField("Do not exceed (units)", limit) { limit = it }
                OutlinedTextField(reference, { reference = it.take(40) }, label = { Text("Reference ID (optional)") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                if (numberDay != null) {
                    OutlinedTextField(
                        number, { t -> number = t.filter { it.isDigit() || it == '.' }.take(10) },
                        label = { Text("Number on meter (optional)") }, supportingText = { Text("As read on ${Format.day(numberDay)}") },
                        singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal), modifier = Modifier.fillMaxWidth(),
                    )
                }
                error?.let { Hint(it, Warn) }
            }
        },
        confirmButton = {
            TextButton(
                onClick = {
                    onSave(
                        initial.copy(
                            referenceId = reference.trim().ifEmpty { null },
                            softUnits = soft.toIntOrNull(), alarmUnits = alarm.toIntOrNull(), limitUnits = limit.toIntOrNull(),
                            readingUnits = number.toDoubleOrNull(), readingDay = numberDay.takeIf { number.isNotEmpty() },
                        )
                    )
                },
                enabled = error == null,
            ) { Text("Save") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

@Composable
private fun UnitsField(label: String, value: String, onChange: (String) -> Unit) = OutlinedTextField(
    value = value, onValueChange = { t -> onChange(t.filter { it.isDigit() }.take(5)) }, label = { Text(label) }, singleLine = true,
    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number), modifier = Modifier.fillMaxWidth(),
)
