package com.powerwatch.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.powerwatch.R
import com.powerwatch.data.BillUsage
import com.powerwatch.data.DeviceEntity
import com.powerwatch.data.MeterEntity
import com.powerwatch.data.MeterPeriodEntity
import com.powerwatch.data.MeterTotal
import com.powerwatch.data.MeterUsage
import com.powerwatch.data.PeriodUsage
import com.powerwatch.data.UnitLevel
import com.powerwatch.util.Format
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset

/** Units used per electricity meter, from the dates each meter was in use. */
@Composable
fun MetersCard(vm: AppViewModel, device: DeviceEntity, today: LocalDate) {
    val periods by remember(device.id) { vm.repo.meterPeriods(device.id) }.collectAsStateWithLifecycle(emptyList())
    val meters by remember(device.id) { vm.repo.meters(device.id) }.collectAsStateWithLifecycle(emptyList())
    val from = MeterUsage.BEGINNING // daily rows are few; a reading may predate any period
    val days by remember(device.id, from, today) { vm.repo.daysBetween(device.id, from, today.toString()) }.collectAsStateWithLifecycle(emptyList())
    val totals = MeterUsage.totals(device.meterCount, periods, days, today)
    var editCount by remember { mutableStateOf(false) }
    var settingsFor by remember { mutableStateOf<MeterEntity?>(null) }
    var editing by remember { mutableStateOf<MeterPeriodEntity?>(null) }

    Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)) {
        Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Units by meter", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                if (totals.isNotEmpty()) TextButton(onClick = { editCount = true }) { Text("${totals.size} meter${if (totals.size == 1) "" else "s"}") }
            }
            if (totals.isEmpty()) {
                Hint("Tell the app how many electricity meters you have and the dates each one was in use, and it shows the units used on each.")
                Button(onClick = { editCount = true }, modifier = Modifier.fillMaxWidth()) { Text("Set up meters") }
            }
            totals.forEachIndexed { i, m ->
                if (i > 0) HorizontalDivider()
                val meter = meters.firstOrNull { it.meterNo == m.number } ?: MeterEntity(device.id, m.number)
                MeterRow(
                    m, meter, MeterUsage.bill(meter, MeterUsage.effective(device.meterCount, meters, periods), days, today),
                    onSettings = { settingsFor = meter },
                    onAdd = {
                        editing = MeterPeriodEntity(deviceId = device.id, meterNo = m.number, startDay = MeterUsage.suggestedStart(periods, today).toString(), endDay = null)
                    },
                    onEdit = { editing = it },
                )
            }
            if (totals.isNotEmpty()) Hint("1 unit = 1 kWh. Start and end days are both counted. Updates with live readings and after a cloud sync.")
        }
    }

    if (editCount) {
        MeterCountDialog(
            current = device.meterCount, periods = periods,
            onSave = { vm.setMeterCount(device.id, it); editCount = false }, onDismiss = { editCount = false },
        )
    }
    settingsFor?.let { meter ->
        MeterDialog(
            initial = meter, hasDates = periods.any { it.meterNo == meter.meterNo }, single = device.meterCount == 1, existing = periods, today = today,
            onSave = { m, p -> vm.saveMeter(m, p); settingsFor = null }, onDismiss = { settingsFor = null },
        )
    }
    editing?.let { p ->
        PeriodDialog(
            initial = p, existing = periods,
            onSave = { vm.saveMeterPeriod(it); editing = null },
            onDelete = { vm.deleteMeterPeriod(p.id); editing = null },
            onDismiss = { editing = null },
        )
    }
}

@Composable
private fun MeterRow(m: MeterTotal, meter: MeterEntity, bill: BillUsage?, onSettings: () -> Unit, onAdd: () -> Unit, onEdit: (MeterPeriodEntity) -> Unit) {
    Column {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(painterResource(R.drawable.ic_meter), contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(32.dp))
            Column(Modifier.weight(1f).padding(start = 12.dp)) {
                Text("Meter ${m.number}", fontWeight = FontWeight.SemiBold)
                meter.referenceId?.let { Hint("Ref $it") }
            }
            Text(bill?.let { Format.units(it.kwh) } ?: "—", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
        }
        if (bill != null) {
            UnitStatus(bill.kwh, meter)
            bill.nextReading?.let { Hint("Bill cycle since ${Format.day(bill.from.toString())} · next reading about ${Format.day(it.toString())}") }
            bill.meterNumber?.let { Hint("Meter should now show about ${Format.units(it)}") }
            if (bill.nextReading != null && bill.daysRecorded < bill.daysElapsed) Hint("Only ${bill.daysRecorded} of ${bill.daysElapsed} days recorded, so the bill may be higher.")
        }
        m.periods.forEach { PeriodRow(it, onEdit) }
        if (m.periods.size > 1) Hint("All periods together: ${Format.units(m.kwh)}")
        Row {
            TextButton(onClick = onSettings) { Text("Limits & reading") }
            TextButton(onClick = onAdd) { Text(if (m.periods.isEmpty()) "Set dates" else "Add period") }
        }
    }
}

/** Bar towards the unit limit with what is left, coloured once a threshold is reached. */
@Composable
private fun UnitStatus(kwh: Double, meter: MeterEntity) {
    val level = MeterUsage.level(kwh, meter)
    val limit = meter.limitUnits
    Column(Modifier.padding(vertical = 6.dp)) {
        if (limit != null) ValueBar((kwh / limit).toFloat().coerceIn(0f, 1f))
        val text = when {
            level == UnitLevel.LIMIT -> "Limit of $limit units reached"
            level == UnitLevel.ALARM -> "Past the ${meter.alarmUnits} unit alarm"
            level == UnitLevel.SOFT -> "Past the ${meter.softUnits} unit soft alarm"
            limit != null -> "${Format.units(limit - kwh)} left of $limit"
            else -> null
        }
        text?.let {
            Text(it, style = MaterialTheme.typography.bodySmall, color = if (level > UnitLevel.NONE) Warn else MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
private fun PeriodRow(u: PeriodUsage, onEdit: (MeterPeriodEntity) -> Unit) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text("${Format.day(u.period.startDay)} – ${u.period.endDay?.let { Format.day(it) } ?: "now"}", style = MaterialTheme.typography.bodyMedium)
            val notes = buildList {
                add(Format.units(u.kwh))
                if (u.daysElapsed == 0) add("not started")
                else if (u.daysRecorded < u.daysElapsed) add("only ${u.daysRecorded} of ${u.daysElapsed} days recorded")
                if (u.estimated) add("part estimated")
            }
            Hint(notes.joinToString(" · "))
        }
        TextButton(onClick = { onEdit(u.period) }) { Text("Edit") }
    }
}

@Composable
private fun MeterCountDialog(current: Int, periods: List<MeterPeriodEntity>, onSave: (Int) -> Unit, onDismiss: () -> Unit) {
    var text by remember { mutableStateOf(if (current > 0) current.toString() else "") }
    val count = text.toIntOrNull()?.takeIf { it in 1..MeterUsage.MAX_METERS }
    val lost = if (count == null) 0 else periods.count { it.meterNo > count }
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
                if (lost > 0) Text("This deletes the $lost saved date period(s) of the meters you are removing. Recorded usage is kept.", color = Warn, style = MaterialTheme.typography.bodySmall)
            }
        },
        confirmButton = { TextButton(onClick = { count?.let(onSave) }, enabled = count != null) { Text("Save") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

private enum class DateField { START, END }

/** Everything here is optional: an empty threshold is simply off, and dates can be added later. */
@Composable
private fun MeterDialog(
    initial: MeterEntity, hasDates: Boolean, single: Boolean, existing: List<MeterPeriodEntity>, today: LocalDate,
    onSave: (MeterEntity, MeterPeriodEntity?) -> Unit, onDismiss: () -> Unit,
) {
    var reference by remember { mutableStateOf(initial.referenceId.orEmpty()) }
    var soft by remember { mutableStateOf(initial.softUnits?.toString().orEmpty()) }
    var alarm by remember { mutableStateOf(initial.alarmUnits?.toString().orEmpty()) }
    var limit by remember { mutableStateOf(initial.limitUnits?.toString().orEmpty()) }
    var readingDay by remember { mutableStateOf(initial.readingDay) }
    var readingUnits by remember { mutableStateOf(initial.readingUnits?.let { java.math.BigDecimal.valueOf(it).stripTrailingZeros().toPlainString() }.orEmpty()) }
    var pickReading by remember { mutableStateOf(false) }
    var start by remember { mutableStateOf<String?>(null) }
    var end by remember { mutableStateOf<String?>(null) }
    val inOrder = MeterUsage.thresholdsInOrder(soft.toIntOrNull(), alarm.toIntOrNull(), limit.toIntOrNull())
    val period = start?.let { MeterPeriodEntity(deviceId = initial.deviceId, meterNo = initial.meterNo, startDay = it, endDay = end) }
    val error = when {
        !inOrder -> "Use rising numbers: soft alarm, then alarm, then limit."
        readingDay?.let { it > today.toString() } == true -> "The last reading cannot be in the future."
        readingUnits.isNotEmpty() && readingUnits.toDoubleOrNull() == null -> "The meter number at reading is not a number."
        else -> period?.let { periodError(it, existing) }
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Meter ${initial.meterNo}") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(reference, { reference = it.take(40) }, label = { Text("Reference ID (optional)") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                UnitsField("Soft alarm at (units)", soft) { soft = it }
                UnitsField("Alarm at (units)", alarm) { alarm = it }
                UnitsField("Do not exceed (units)", limit) { limit = it }
                Hint("When did the biller last read this meter? Limits then count from that day and restart every month.")
                OutlinedButton(onClick = { pickReading = true }, modifier = Modifier.fillMaxWidth()) { Text("Last reading: ${readingDay?.let { Format.day(it) } ?: "not set"}") }
                if (readingDay != null) {
                    OutlinedTextField(
                        readingUnits, { t -> readingUnits = t.filter { it.isDigit() || it == '.' }.take(10) }, label = { Text("Number on meter then (optional)") },
                        singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal), modifier = Modifier.fillMaxWidth(),
                    )
                    TextButton(onClick = { readingDay = null; readingUnits = "" }) { Text("Clear reading") }
                }
                if (pickReading) DayPicker(readingDay ?: today.toString(), onPick = { readingDay = it; pickReading = false }, onDismiss = { pickReading = false })
                if (!hasDates) {
                    Hint(
                        if (single) "With one meter you can leave these empty if a reading date is set."
                        else "When was this meter in use? Optional, but its units are only counted once a start date is set."
                    )
                    DateButtons(start, end, onStart = { start = it }, onEnd = { end = it })
                }
                error?.let { Text(it, color = Warn, style = MaterialTheme.typography.bodySmall) }
            }
        },
        confirmButton = {
            TextButton(
                onClick = {
                    onSave(
                        initial.copy(
                            referenceId = reference.trim().ifEmpty { null },
                            softUnits = soft.toIntOrNull(), alarmUnits = alarm.toIntOrNull(), limitUnits = limit.toIntOrNull(),
                            readingDay = readingDay, readingUnits = readingUnits.toDoubleOrNull(),
                        ),
                        period,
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

private fun periodError(p: MeterPeriodEntity, existing: List<MeterPeriodEntity>): String? {
    if (p.endDay != null && p.endDay < p.startDay) return "The end date is before the start date."
    val clash = MeterUsage.overlapping(p, existing) ?: return null
    return "Overlaps Meter ${clash.meterNo} (${Format.day(clash.startDay)} – ${clash.endDay?.let { Format.day(it) } ?: "now"}). " +
        "Change these dates, or edit that period first. A day can belong to one meter only."
}

@Composable
private fun DateButtons(start: String?, end: String?, onStart: (String) -> Unit, onEnd: (String?) -> Unit) {
    var picking by remember { mutableStateOf<DateField?>(null) }
    OutlinedButton(onClick = { picking = DateField.START }, modifier = Modifier.fillMaxWidth()) { Text("Start: ${start?.let { Format.day(it) } ?: "not set"}") }
    OutlinedButton(onClick = { picking = DateField.END }, enabled = start != null, modifier = Modifier.fillMaxWidth()) { Text("End: ${end?.let { Format.day(it) } ?: "not set (still in use)"}") }
    if (end != null) TextButton(onClick = { onEnd(null) }) { Text("Clear end date") }
    picking?.let { field ->
        DayPicker(
            initial = (if (field == DateField.START) start else end ?: start) ?: LocalDate.now().toString(),
            onPick = { if (field == DateField.START) onStart(it) else onEnd(it); picking = null },
            onDismiss = { picking = null },
        )
    }
}

@Composable
private fun PeriodDialog(
    initial: MeterPeriodEntity, existing: List<MeterPeriodEntity>,
    onSave: (MeterPeriodEntity) -> Unit, onDelete: () -> Unit, onDismiss: () -> Unit,
) {
    var start by remember { mutableStateOf(initial.startDay) }
    var end by remember { mutableStateOf(initial.endDay) }
    val candidate = initial.copy(startDay = start, endDay = end)
    val error = periodError(candidate, existing)
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Meter ${initial.meterNo} dates") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                DateButtons(start, end, onStart = { start = it }, onEnd = { end = it })
                error?.let { Text(it, color = Warn, style = MaterialTheme.typography.bodySmall) }
                if (initial.id != 0L) TextButton(onClick = onDelete) { Text("Delete this period", color = Warn) }
            }
        },
        confirmButton = { TextButton(onClick = { onSave(candidate) }, enabled = error == null) { Text("Save") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

/** The Material picker works in UTC midnights, so convert with UTC on both sides. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun DayPicker(initial: String, onPick: (String) -> Unit, onDismiss: () -> Unit) {
    val state = rememberDatePickerState(
        initialSelectedDateMillis = LocalDate.parse(initial).atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli(),
    )
    DatePickerDialog(
        onDismissRequest = onDismiss,
        confirmButton = {
            TextButton(
                onClick = { state.selectedDateMillis?.let { onPick(Instant.ofEpochMilli(it).atZone(ZoneOffset.UTC).toLocalDate().toString()) } },
                enabled = state.selectedDateMillis != null,
            ) { Text("OK") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    ) { DatePicker(state) }
}

@Composable
private fun Hint(text: String) = Text(text, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
