package com.powerwatch.data

import com.powerwatch.util.Format
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale

data class MeterReport(val meter: MeterEntity, val monthKwh: Double, val bill: BillUsage?)

data class DeviceReport(
    val name: String,
    val todayKwh: Double,
    val yesterdayKwh: Double?,
    val monthKwh: Double,
    /** Meter in use today, null if none is set for today. */
    val activeMeter: Int?,
    val meters: List<MeterReport>,
    /** Last seven days, oldest first; null where nothing was recorded. */
    val week: List<Pair<LocalDate, Double?>>,
    /** When the energy counter was last read, already formatted. */
    val lastRead: String?,
)

/** Builds the daily email. Pure text in, text out. HTML is table-based with inline styles, as mail apps require. */
object DailyReport {
    private val dateFmt = DateTimeFormatter.ofPattern("EEEE d MMMM yyyy", Locale.ENGLISH)
    private val dayFmt = DateTimeFormatter.ofPattern("EEE", Locale.ENGLISH)

    fun build(
        device: DeviceEntity, meters: List<MeterEntity>, savedPeriods: List<MeterPeriodEntity>,
        days: List<DailyEntity>, today: LocalDate, lastRead: String?,
    ): DeviceReport {
        val byDay = days.associateBy { it.day }
        val periods = MeterUsage.effective(device.meterCount, meters, savedPeriods)
        val monthStart = today.withDayOfMonth(1)
        return DeviceReport(
            name = device.name,
            todayKwh = byDay[today.toString()]?.kwh ?: 0.0,
            yesterdayKwh = byDay[today.minusDays(1).toString()]?.kwh,
            monthKwh = days.filter { it.day >= monthStart.toString() && it.day <= today.toString() }.sumOf { it.kwh },
            activeMeter = periods.firstOrNull { MeterUsage.covers(it, today) }?.meterNo,
            meters = meters.map { MeterReport(it, MeterUsage.unitsBetween(it.meterNo, periods, days, monthStart, today), MeterUsage.bill(it, periods, days, today)) },
            week = (6L downTo 0L).map { today.minusDays(it) }.map { it to byDay[it.toString()]?.kwh },
            lastRead = lastRead,
        )
    }

    fun subject(reports: List<DeviceReport>, today: LocalDate): String =
        "PowerWatch: ${Format.units(reports.sumOf { it.todayKwh })} today (${Format.day(today.toString())})"

    fun text(reports: List<DeviceReport>, today: LocalDate): String = reports.joinToString("\n\n") { r ->
        buildList {
            add("${r.name} - ${dateFmt.format(today)}")
            add("Today: ${Format.units(r.todayKwh)}" + (r.activeMeter?.let { " on Meter $it" } ?: ""))
            add("This month: ${Format.units(r.monthKwh)}")
            r.meters.forEach { m ->
                add("Meter ${m.meter.meterNo}: ${Format.units(m.monthKwh)} this month" + (m.bill?.let { ", ${Format.units(it.kwh)} since ${Format.day(it.from.toString())}" } ?: ""))
            }
            r.lastRead?.let { add("Last reading received: $it") }
        }.joinToString("\n")
    }

    fun html(reports: List<DeviceReport>, today: LocalDate): String = """
<!DOCTYPE html><html lang="en"><head><meta charset="utf-8"><meta name="viewport" content="width=device-width,initial-scale=1"><title>PowerWatch daily report</title></head>
<body style="margin:0;padding:0;background:#eef3f1;font-family:-apple-system,'Segoe UI',Roboto,Arial,sans-serif;color:#17211e">
<table role="presentation" width="100%" cellpadding="0" cellspacing="0" style="background:#eef3f1"><tr><td align="center" style="padding:24px 12px">
<table role="presentation" width="100%" cellpadding="0" cellspacing="0" style="max-width:560px">
<tr><td style="padding:0 4px 16px"><div style="font-size:20px;font-weight:700;color:#0e7c66">PowerWatch</div><div style="font-size:14px;color:#5b6a66">${dateFmt.format(today)}</div></td></tr>
${reports.joinToString("") { device(it, today) }}
<tr><td style="padding:8px 4px;font-size:12px;line-height:18px;color:#5b6a66">1 unit = 1 kWh. Measured by your smart breaker, so the electricity company's meter can differ slightly. Change the time or switch this off in PowerWatch, Settings, Email alerts.</td></tr>
</table></td></tr></table></body></html>""".trim()

    private fun device(r: DeviceReport, today: LocalDate): String {
        val diff = r.yesterdayKwh?.let { y ->
            val d = r.todayKwh - y
            if (kotlin.math.abs(d) < 0.05) "Same as yesterday" else "${Format.units(kotlin.math.abs(d))} ${if (d > 0) "more" else "less"} than yesterday"
        }
        val unassigned = r.monthKwh - r.meters.sumOf { it.monthKwh }
        return """
<tr><td style="background:#0e7c66;border-radius:14px;padding:22px;color:#ffffff">
<div style="font-size:14px;color:#cdebe3">${esc(r.name)} today</div>
<div style="font-size:40px;line-height:48px;font-weight:700">${Format.units(r.todayKwh)}</div>
<div style="font-size:14px;color:#cdebe3">${listOfNotNull(r.activeMeter?.let { "Running on Meter $it" }, diff).joinToString(" &middot; ")}</div>
<table role="presentation" width="100%" cellpadding="0" cellspacing="0" style="margin-top:16px;border-top:1px solid #3d9684"><tr>
<td style="padding-top:12px;font-size:14px;color:#cdebe3">This month so far</td><td align="right" style="padding-top:12px;font-size:18px;font-weight:700;color:#ffffff">${Format.units(r.monthKwh)}</td></tr></table>
</td></tr><tr><td height="14"></td></tr>
${r.meters.joinToString("") { meter(it, it.meter.meterNo == r.activeMeter) }}
${if (r.meters.isNotEmpty() && unassigned >= 0.05) note("${Format.units(unassigned)} this month fall on days not assigned to any meter. Set the meter dates in the app to include them.") else ""}
${week(r, today)}
${r.lastRead?.let { note("Last reading received from the breaker: ${esc(it)}.") } ?: ""}"""
    }

    private fun meter(m: MeterReport, active: Boolean): String {
        val bill = m.bill
        val level = bill?.let { MeterUsage.level(it.kwh, m.meter) } ?: UnitLevel.NONE
        val color = when (level) { UnitLevel.LIMIT, UnitLevel.ALARM -> "#b3261e"; UnitLevel.SOFT -> "#9a5b00"; else -> "#0e7c66" }
        val limit = m.meter.limitUnits
        val badge = if (active) """ <span style="font-size:12px;font-weight:600;color:#0e7c66;background:#d9efe9;border-radius:10px;padding:2px 8px">In use</span>""" else ""
        val status = when {
            bill == null -> "No dates set for this meter yet."
            limit != null && bill.kwh >= limit -> "Over the limit of $limit units."
            limit != null -> "${Format.units(limit - bill.kwh)} left of $limit."
            else -> ""
        }
        val rows = buildList {
            add("This month" to Format.units(m.monthKwh))
            if (bill != null) add((if (bill.nextReading != null) "Bill cycle since ${Format.day(bill.from.toString())}" else "Since ${Format.day(bill.from.toString())}") to Format.units(bill.kwh))
            bill?.nextReading?.let { add("Next reading, about" to Format.day(it.toString())) }
            bill?.meterNumber?.let { add("Meter should show about" to Format.units(it)) }
            if (bill != null && bill.daysRecorded < bill.daysElapsed) add("Days recorded" to "${bill.daysRecorded} of ${bill.daysElapsed}")
        }
        return card(
            """<table role="presentation" width="100%" cellpadding="0" cellspacing="0"><tr><td style="font-size:17px;font-weight:700">Meter ${m.meter.meterNo}$badge${m.meter.referenceId?.let { """<div style="font-size:12px;font-weight:400;color:#5b6a66">Ref ${esc(it)}</div>""" } ?: ""}</td>
<td align="right" style="font-size:22px;font-weight:700;color:$color;white-space:nowrap">${bill?.let { Format.units(it.kwh) } ?: "&ndash;"}</td></tr></table>
${if (bill != null && limit != null) bar(bill.kwh / limit, color) else ""}
<div style="font-size:14px;color:${if (level == UnitLevel.NONE) "#5b6a66" else color};padding:8px 0 4px">$status</div>
<table role="presentation" width="100%" cellpadding="0" cellspacing="0">${rows.joinToString("") { (k, v) -> """<tr><td style="padding:6px 0;border-top:1px solid #e4ebe9;font-size:14px;color:#5b6a66">$k</td><td align="right" style="padding:6px 0;border-top:1px solid #e4ebe9;font-size:14px;font-weight:600">$v</td></tr>""" }}</table>"""
        )
    }

    private fun week(r: DeviceReport, today: LocalDate): String {
        val max = r.week.maxOf { it.second ?: 0.0 }.coerceAtLeast(0.01)
        return card(
            """<div style="font-size:17px;font-weight:700;padding-bottom:8px">Last 7 days</div><table role="presentation" width="100%" cellpadding="0" cellspacing="0">${
                r.week.joinToString("") { (d, v) ->
                    """<tr><td width="52" style="font-size:13px;color:#5b6a66;padding:4px 0">${if (d == today) "Today" else dayFmt.format(d)}</td><td style="padding:4px 10px 4px 0">${bar((v ?: 0.0) / max, if (d == today) "#0e7c66" else "#7fbdb0")}</td><td width="56" align="right" style="font-size:13px;font-weight:600">${v?.let { String.format(Locale.US, "%.2f", it) } ?: "&ndash;"}</td></tr>"""
                }
            }</table>"""
        )
    }

    private fun card(body: String) = """<tr><td style="background:#ffffff;border-radius:14px;padding:18px 20px">$body</td></tr><tr><td height="14"></td></tr>"""

    private fun note(text: String) = """<tr><td style="padding:0 4px 14px;font-size:13px;line-height:19px;color:#5b6a66">$text</td></tr>"""

    private fun bar(fraction: Double, color: String): String {
        val pct = (fraction * 100).toInt().coerceIn(0, 100)
        val fill = if (pct > 0) """<td width="$pct%" height="10" style="background:$color;border-radius:5px;font-size:0;line-height:0">&nbsp;</td>""" else ""
        val rest = if (pct < 100) """<td height="10" style="font-size:0;line-height:0">&nbsp;</td>""" else ""
        return """<table role="presentation" width="100%" cellpadding="0" cellspacing="0" style="background:#e4ebe9;border-radius:5px;margin-top:4px"><tr>$fill$rest</tr></table>"""
    }

    private fun esc(s: String) = s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;")
}
