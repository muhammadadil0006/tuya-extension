package com.powerwatch.ui

import com.powerwatch.data.DailyEntity
import com.powerwatch.data.HourlyEntity
import com.powerwatch.data.Source
import com.powerwatch.util.Format
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.time.format.TextStyle
import java.time.temporal.TemporalAdjusters
import java.util.Locale

enum class GraphMode(val label: String) { DAY("Day"), WEEK("Week"), MONTH("Month") }

/** The span a graph shows: [from]..[to] inclusive, plus the navigation label. */
data class GraphWindow(val mode: GraphMode, val offset: Int, val from: LocalDate, val to: LocalDate, val title: String) {
    val canGoForward: Boolean get() = offset < 0

    fun fromDay(): String = from.toString()
    fun toDay(): String = to.toString()
    fun startMs(zone: ZoneId): Long = from.atStartOfDay(zone).toInstant().toEpochMilli()
    fun endMs(zone: ZoneId): Long = to.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli()

    companion object {
        private val dm = DateTimeFormatter.ofPattern("d MMM", Locale.getDefault())
        private val dmy = DateTimeFormatter.ofPattern("EEE d MMM", Locale.getDefault())
        private val my = DateTimeFormatter.ofPattern("MMMM yyyy", Locale.getDefault())

        /** [offset] 0 is the current day/week/month; -1 the one before, and so on. */
        fun of(mode: GraphMode, offset: Int, today: LocalDate): GraphWindow = when (mode) {
            GraphMode.DAY -> {
                val d = today.plusDays(offset.toLong())
                val title = when (offset) { 0 -> "Today"; -1 -> "Yesterday"; else -> dmy.format(d) }
                GraphWindow(mode, offset, d, d, title)
            }
            GraphMode.WEEK -> {
                val monday = today.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY)).plusWeeks(offset.toLong())
                val sunday = monday.plusDays(6)
                val title = if (offset == 0) "This week" else "${dm.format(monday)} – ${dm.format(sunday)}"
                GraphWindow(mode, offset, monday, sunday, title)
            }
            GraphMode.MONTH -> {
                val ym = YearMonth.from(today).plusMonths(offset.toLong())
                GraphWindow(mode, offset, ym.atDay(1), ym.atEndOfMonth(), if (offset == 0) "This month" else my.format(ym))
            }
        }
    }
}

/** One bar. [caption] is what the user sees after tapping it. */
data class Bar(val label: String, val value: Double, val estimated: Boolean, val cloud: Boolean, val caption: String)

object GraphModel {
    private val hm = DateTimeFormatter.ofPattern("HH:mm", Locale.getDefault())
    private val dayCap = DateTimeFormatter.ofPattern("EEE d MMM", Locale.getDefault())

    private fun note(source: Int) = when (source) {
        Source.ESTIMATED -> " · estimated (app was not live)"
        Source.CLOUD -> " · from Tuya cloud"
        else -> ""
    }

    /** 24 bars for one local day, one per clock hour. Hours with no row are zero. */
    fun hourBars(day: LocalDate, hours: List<HourlyEntity>, zone: ZoneId): List<Bar> {
        val byTs = hours.associateBy { it.hourTs }
        val out = ArrayList<Bar>()
        var cursor: ZonedDateTime = day.atStartOfDay(zone)
        val end = day.plusDays(1).atStartOfDay(zone)
        while (cursor.isBefore(end)) {
            val ts = cursor.toInstant().toEpochMilli()
            val h = byTs[ts]
            val range = "${hm.format(cursor)}–${hm.format(cursor.plusHours(1))}"
            val kwh = h?.kwh ?: 0.0
            val power = if (h != null && h.samples > 0) " · avg ${Format.power(h.avgPowerW)} · peak ${Format.power(h.maxPowerW)}" else ""
            val rev = if (h != null && h.reverseKwh > 0.004) " · reverse ${Format.kwh(h.reverseKwh)}" else ""
            out.add(Bar("${cursor.hour}", kwh, h?.source == Source.ESTIMATED, h?.source == Source.CLOUD, "$range · ${Format.kwh(kwh)}$power$rev${note(h?.source ?: Source.LIVE)}"))
            cursor = cursor.plusHours(1)
        }
        return out
    }

    /** One bar per calendar day in the window (7 for a week, 28–31 for a month). */
    fun dayBars(window: GraphWindow, days: List<DailyEntity>): List<Bar> {
        val byDay = days.associateBy { it.day }
        val out = ArrayList<Bar>()
        var d = window.from
        while (!d.isAfter(window.to)) {
            val row = byDay[d.toString()]
            val kwh = row?.kwh ?: 0.0
            val label = if (window.mode == GraphMode.WEEK) d.dayOfWeek.getDisplayName(TextStyle.SHORT, Locale.getDefault()).take(3) else "${d.dayOfMonth}"
            val peak = if (row != null && row.peakW > 0) " · peak ${Format.power(row.peakW)}" else ""
            val rev = if (row != null && row.reverseKwh > 0.004) " · reverse ${Format.kwh(row.reverseKwh)}" else ""
            out.add(Bar(label, kwh, row?.source == Source.ESTIMATED, row?.source == Source.CLOUD, "${dayCap.format(d)} · ${Format.kwh(kwh)}$peak$rev${note(row?.source ?: Source.LIVE)}"))
            d = d.plusDays(1)
        }
        return out
    }

    /** Tidy Y-axis maximum for kWh bars so labels do not jump around. */
    fun niceKwhCeil(v: Double): Double {
        if (v <= 0.0) return 0.1
        val steps = doubleArrayOf(0.1, 0.2, 0.5, 1.0, 2.0, 5.0, 10.0, 20.0, 50.0, 100.0, 200.0, 500.0)
        return steps.firstOrNull { it >= v } ?: (Math.ceil(v / 500.0) * 500.0)
    }

    fun periodText(startTs: Long, endTs: Long, zone: ZoneId): String {
        val s = Instant.ofEpochMilli(startTs).atZone(zone)
        val e = Instant.ofEpochMilli(endTs).atZone(zone)
        return "${dayCap.format(s)}, ${hm.format(s)}–${hm.format(e)}"
    }
}
