package com.powerwatch.util

import java.util.Locale

object Format {
    fun power(w: Double?): String = when {
        w == null -> "—"
        w >= 1000 -> String.format(Locale.US, "%.2f kW", w / 1000)
        else -> String.format(Locale.US, "%.0f W", w)
    }

    fun kwh(v: Double?): String = if (v == null) "—" else String.format(Locale.US, "%.2f kWh", v)

    /** Electricity-bill units: 1 unit = 1 kWh. */
    fun units(kwh: Double): String = String.format(Locale.US, "%.2f units", kwh)

    /** "2026-12-08" → "8 Dec 2026". */
    fun day(yyyyMmDd: String): String = "${yyyyMmDd.takeLast(2).toInt()} ${month(yyyyMmDd.take(7))}"

    /** Minutes after midnight → "9:05 PM". */
    fun time(minuteOfDay: Int): String {
        val h = minuteOfDay / 60
        return String.format(Locale.US, "%d:%02d %s", if (h % 12 == 0) 12 else h % 12, minuteOfDay % 60, if (h < 12) "AM" else "PM")
    }

    fun amps(v: Double?): String = if (v == null) "—" else String.format(Locale.US, "%.2f A", v)

    fun pf(v: Double?): String = if (v == null) "—" else String.format(Locale.US, "%.2f", v)

    fun volts(v: Double?): String = if (v == null) "—" else String.format(Locale.US, "%.0f V", v)

    /** "2026-12" → "Dec 2026". */
    fun month(yyyyMm: String): String {
        val (y, m) = yyyyMm.split("-").let { it[0] to it[1].toInt() }
        val names = listOf("Jan", "Feb", "Mar", "Apr", "May", "Jun", "Jul", "Aug", "Sep", "Oct", "Nov", "Dec")
        return "${names[m - 1]} $y"
    }
}
