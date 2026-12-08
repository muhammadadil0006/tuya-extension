package com.powerwatch.util

import java.util.Locale

object Format {
    fun power(w: Double?): String = when {
        w == null -> "—"
        w >= 1000 -> String.format(Locale.US, "%.2f kW", w / 1000)
        else -> String.format(Locale.US, "%.0f W", w)
    }

    fun kwh(v: Double?): String = if (v == null) "—" else String.format(Locale.US, "%.2f kWh", v)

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
