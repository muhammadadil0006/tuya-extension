package com.powerwatch.data

import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.YearMonth
import java.time.ZoneId

/** One bill cycle of one meter: from one reading up to the next. */
data class CycleUsage(
    /** Day of the reading that opened the cycle; the first day counted. */
    val from: LocalDate,
    /** Day of the next reading. It belongs to the following cycle. */
    val until: LocalDate,
    /** This meter's share of each recorded day of the cycle, oldest first. */
    val days: List<DailyEntity>,
    /** Days of the cycle so far on which the meter was in use, recorded or not. */
    val daysElapsed: Int,
    /** When the meter is in use during the whole cycle: start and (exclusive) end of each stretch. */
    val inUse: List<Pair<LocalDateTime, LocalDateTime>>,
) {
    val kwh: Double get() = days.sumOf { it.kwh }
    val daysRecorded: Int get() = days.size
    val estimated: Boolean get() = days.any { it.source == Source.ESTIMATED }
}

/**
 * Splits a device's daily energy between the electricity meters feeding the house. Each meter has
 * days of the month on which it is switched on, switched off and read, and everything repeats
 * monthly from those. A day on which the supply is switched is split at the switching time using
 * the recorded hours, so every unit counts for exactly one meter. Totals always come from the
 * stored rows, so live readings and cloud syncs change them without any extra bookkeeping.
 */
class MeterUsage(
    private val count: Int,
    private val meters: List<MeterEntity>,
    private val days: List<DailyEntity>,
    /** Hourly rows of the switch days; other hours are ignored. */
    hours: List<HourlyEntity>,
    private val now: LocalDateTime,
    zone: ZoneId = ZoneId.systemDefault(),
) {
    private val today = now.toLocalDate()

    /** Energy per hour of the day, for the days that have hourly rows. */
    private val hourly: Map<String, DoubleArray> = HashMap<String, DoubleArray>().apply {
        for (h in hours) {
            val at = Instant.ofEpochMilli(h.hourTs).atZone(zone)
            getOrPut(at.toLocalDate().toString()) { DoubleArray(24) }[at.hour] += h.kwh
        }
    }

    fun meter(meterNo: Int, deviceId: String): MeterEntity = meters.firstOrNull { it.meterNo == meterNo } ?: MeterEntity(deviceId, meterNo)

    /** A lone meter without switch days supplies the house all the time. */
    fun inUse(m: MeterEntity, at: LocalDateTime = now): Boolean = when {
        m.meterNo > count -> false
        m.onDay == null || m.offDay == null -> count == 1
        else -> covers(m, at)
    }

    fun activeMeter(): MeterEntity? = meters.firstOrNull { inUse(it) }

    /** Next time after now at which the meter is switched on. */
    fun nextOn(m: MeterEntity): LocalDateTime? {
        val day = m.onDay ?: return null
        return (0L..2L).map { switchTime(YearMonth.from(today).plusMonths(it), day, m.onMinute) }.firstOrNull { it > now }
    }

    /** The cycle running today, or null while the meter has no days set. */
    fun current(m: MeterEntity): CycleUsage? {
        val cycleDay = m.cycleDay ?: return null
        if (count > 1 && !m.hasSwitchDays) return null
        val from = cycleStart(cycleDay, today)
        return cycle(m, from, onDayOfMonth(YearMonth.from(from).plusMonths(1), cycleDay))
    }

    /** The current cycle and all earlier ones with recorded usage, newest first. */
    fun cycles(m: MeterEntity): List<CycleUsage> {
        val current = current(m) ?: return emptyList()
        val first = days.minOfOrNull { it.day }?.let(LocalDate::parse) ?: return listOf(current)
        val cycleDay = m.cycleDay!!
        val earlier = generateSequence(YearMonth.from(current.from).minusMonths(1)) { it.minusMonths(1) }
            .map { onDayOfMonth(it, cycleDay) to onDayOfMonth(it.plusMonths(1), cycleDay) }
            .takeWhile { it.second > first }
            .map { (from, until) -> cycle(m, from, until) }
            .filter { it.days.isNotEmpty() }
        return listOf(current) + earlier
    }

    private fun cycle(m: MeterEntity, from: LocalDate, until: LocalDate): CycleUsage {
        val stretches = mutableListOf<Pair<LocalDateTime, LocalDateTime>>()
        var elapsed = 0
        for (day in generateSequence(from) { it.plusDays(1) }.takeWhile { it < until }) {
            val windows = windows(m, day)
            if (windows.any { day.atStartOfDay().plusMinutes(it.first.toLong()) <= now }) elapsed++
            for ((a, b) in windows) {
                val start = day.atStartOfDay().plusMinutes(a.toLong())
                val end = day.atStartOfDay().plusMinutes(b.toLong())
                val last = stretches.lastOrNull()
                if (last != null && last.second == start) stretches[stretches.lastIndex] = last.first to end else stretches += start to end
            }
        }
        return CycleUsage(from, until, share(m, from, until.minusDays(1)), elapsed, stretches)
    }

    /** Parts of [day] on which the meter is in use, as minutes after midnight (end exclusive). */
    private fun windows(m: MeterEntity, day: LocalDate): List<Pair<Int, Int>> {
        val cuts = sortedSetOf(0, DAY_MINUTES)
        if (m.hasSwitchDays) {
            val month = YearMonth.from(day)
            if (onDayOfMonth(month, m.onDay!!) == day) cuts += m.onMinute
            if (onDayOfMonth(month, m.offDay!!) == day) cuts += m.offMinute
        }
        return cuts.zipWithNext().filter { inUse(m, day.atStartOfDay().plusMinutes(it.first.toLong())) }
    }

    /** The meter's part of every recorded day from [from] to [to], both included. */
    private fun share(m: MeterEntity, from: LocalDate, to: LocalDate): List<DailyEntity> =
        days.filter { it.day >= from.toString() && it.day <= minOf(to, today).toString() }.sortedBy { it.day }.mapNotNull { d ->
            val day = LocalDate.parse(d.day)
            val sofar = if (day == today) now.hour * 60 + now.minute + 1 else DAY_MINUTES
            val windows = windows(m, day).filter { it.first < sofar }
            if (windows.isEmpty()) null else d.copy(kwh = d.kwh * fraction(windows, sofar, hourly[d.day]))
        }

    /** Part of a day's energy used inside [windows]. Within an hour, use is taken as even. */
    private fun fraction(windows: List<Pair<Int, Int>>, sofar: Int, hours: DoubleArray?): Double {
        if (windows.sumOf { minOf(it.second, sofar) - it.first } >= sofar) return 1.0
        fun part(from: Int, to: Int) = windows.sumOf { (minOf(it.second, to) - maxOf(it.first, from)).coerceAtLeast(0) }.toDouble() / (to - from)
        val total = hours?.sum() ?: 0.0
        if (total <= 0.0) return part(0, sofar)
        return hours!!.withIndex().filter { it.index * 60 < sofar }.sumOf { (h, kwh) -> kwh * part(h * 60, minOf(h * 60 + 60, sofar)) } / total
    }

    /** Units this meter used from [from] to [to], both included. */
    fun unitsBetween(m: MeterEntity, from: LocalDate, to: LocalDate): Double = share(m, from, to).sumOf { it.kwh }

    /** Number the meter should show now; null unless the user entered the number at a reading. */
    fun meterNumber(m: MeterEntity): Double? {
        val since = m.readingDay ?: return null
        return m.readingUnits?.let { it + unitsBetween(m, LocalDate.parse(since), today) }
    }

    /** Another meter that would be in use at the same time as [m]; that time would count twice. */
    fun clash(m: MeterEntity): MeterEntity? {
        if (!m.hasSwitchDays) return null
        return meters.firstOrNull { o ->
            // Two repeating stretches overlap exactly when one starts inside the other.
            o.meterNo != m.meterNo && o.meterNo <= count && o.hasSwitchDays && LONG_MONTH.let {
                covers(o, switchTime(it, m.onDay!!, m.onMinute)) || covers(m, switchTime(it, o.onDay!!, o.onMinute))
            }
        }
    }

    /**
     * With two meters, one is always on while the other is off. Returns the other meter changed to
     * fit [m], or null if it already does.
     */
    fun counterpart(m: MeterEntity): MeterEntity? {
        if (count != 2 || !m.hasSwitchDays) return null
        val other = meter(3 - m.meterNo, m.deviceId)
        return other.copy(onDay = m.offDay, onMinute = m.offMinute, offDay = m.onDay, offMinute = m.onMinute, readDay = other.readDay ?: m.readDay)
            .takeIf { it != other }
    }

    companion object {
        const val MAX_METERS = 10
        const val BEGINNING = "2000-01-01"

        /** The given day of [month], or its last day when the month is shorter. */
        fun onDayOfMonth(month: YearMonth, day: Int): LocalDate = month.atDay(minOf(day, month.lengthOfMonth()))

        /** Start of the cycle [today] falls in, when a new one opens on every [cycleDay] of the month. */
        fun cycleStart(cycleDay: Int, today: LocalDate): LocalDate {
            val month = YearMonth.from(today)
            return onDayOfMonth(month, cycleDay).takeIf { it <= today } ?: onDayOfMonth(month.minusMonths(1), cycleDay)
        }

        /** Days of the month that are shared between meters because one is switched during the day. */
        fun splitDays(meters: List<MeterEntity>): List<Int> = meters.filter { it.hasSwitchDays }
            .flatMap { m -> listOfNotNull(m.onDay.takeIf { m.onMinute > 0 }, m.offDay.takeIf { m.offMinute > 0 }) }
            // In a shorter month the switch falls on its last day.
            .flatMap { if (it > 28) 28..it else it..it }.distinct().sorted()

        private fun switchTime(month: YearMonth, day: Int, minute: Int): LocalDateTime = onDayOfMonth(month, day).atStartOfDay().plusMinutes(minute.toLong())

        private fun covers(m: MeterEntity, at: LocalDateTime): Boolean {
            val month = YearMonth.from(at)
            val on = switchTime(month, m.onDay!!, m.onMinute)
            val off = switchTime(month, m.offDay!!, m.offMinute)
            return if (m.onDay < m.offDay) at >= on && at < off else at >= on || at < off
        }

        private val LONG_MONTH = YearMonth.of(2026, 1)
        private const val DAY_MINUTES = 24 * 60

        /** Highest threshold that [kwh] has reached. Thresholds left empty are skipped. */
        fun level(kwh: Double, m: MeterEntity): Int = when {
            m.limitUnits != null && kwh >= m.limitUnits -> UnitLevel.LIMIT
            m.alarmUnits != null && kwh >= m.alarmUnits -> UnitLevel.ALARM
            m.softUnits != null && kwh >= m.softUnits -> UnitLevel.SOFT
            else -> UnitLevel.NONE
        }

        /** True when the thresholds that are set rise from soft alarm to alarm to limit. */
        fun thresholdsInOrder(soft: Int?, alarm: Int?, limit: Int?): Boolean =
            listOfNotNull(soft, alarm, limit).let { set -> set.all { it > 0 } && set.zipWithNext().all { (a, b) -> a < b } }
    }
}
