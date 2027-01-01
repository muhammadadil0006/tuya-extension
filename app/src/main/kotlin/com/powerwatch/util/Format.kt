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

    /** "10 Dec – 10 Jan". */
    fun range(from: java.time.LocalDate, to: java.time.LocalDate): String = "${shortDay(from)} – ${shortDay(to)}"

    fun shortDay(d: java.time.LocalDate): String = day(d.toString()).dropLast(5)

    /** "10 Jan", or "10 Jan, 6:00 PM" when it is not midnight. */
    fun moment(t: java.time.LocalDateTime): String {
        val minute = t.hour * 60 + t.minute
        return shortDay(t.toLocalDate()) + if (minute == 0) "" else ", ${time(minute)}"
    }

    /** A stretch of use. One that ends at midnight is shown by its last full day. */
    fun stretch(start: java.time.LocalDateTime, end: java.time.LocalDateTime): String {
        val atMidnight = end.toLocalTime() == java.time.LocalTime.MIDNIGHT
        val last = if (atMidnight) shortDay(end.toLocalDate().minusDays(1)) else moment(end)
        return if (moment(start) == last) last else "${moment(start)} – $last"
    }

    /** 1 → "1st", 22 → "22nd". */
    fun ordinal(n: Int): String = "$n" + when {
        n % 100 in 11..13 -> "th"
        n % 10 == 1 -> "st"
        n % 10 == 2 -> "nd"
        n % 10 == 3 -> "rd"
        else -> "th"
    }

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
