package com.powerwatch.data

import java.time.LocalDate
import java.time.temporal.ChronoUnit

/** Energy recorded while one meter was in use, for one of its date ranges. */
data class PeriodUsage(
    val period: MeterPeriodEntity,
    val kwh: Double,
    /** Days of the period so far that have any recorded data, out of [daysElapsed]. */
    val daysRecorded: Int,
    val daysElapsed: Int,
    val estimated: Boolean,
)

data class MeterTotal(val number: Int, val periods: List<PeriodUsage>) {
    val kwh: Double get() = periods.sumOf { it.kwh }

    /** The period running today, else the most recent one that has started, else the newest. */
    fun current(today: LocalDate): PeriodUsage? =
        periods.firstOrNull { MeterUsage.covers(it.period, today) } ?: periods.firstOrNull { it.daysElapsed > 0 } ?: periods.firstOrNull()
}

/** What counts towards one meter's bill right now. */
data class BillUsage(
    val kwh: Double,
    /** First day counted: the last reading, or the start of the current period when no reading is set. */
    val from: LocalDate,
    /** Expected next reading; null when no reading date is set. */
    val nextReading: LocalDate?,
    val daysRecorded: Int,
    val daysElapsed: Int,
    val estimated: Boolean,
    /** Number the meter should show now; null unless the user entered the number at the last reading. */
    val meterNumber: Double?,
)

/**
 * Splits a device's daily energy between the electricity meters feeding the house, using the dates
 * each meter was in use. Start and end days are both included. Totals are always derived from the
 * daily rows, so live readings and cloud syncs change them without any extra bookkeeping.
 */
object MeterUsage {
    const val MAX_METERS = 10

    fun totals(count: Int, periods: List<MeterPeriodEntity>, days: List<DailyEntity>, today: LocalDate): List<MeterTotal> {
        val byMeter = periods.groupBy { it.meterNo }
        return (1..count).map { n ->
            MeterTotal(n, byMeter[n].orEmpty().sortedByDescending { it.startDay }.map { usage(it, days, today) })
        }
    }

    /** With a single meter and no dates, everything recorded belongs to that meter. */
    fun effective(count: Int, meters: List<MeterEntity>, periods: List<MeterPeriodEntity>): List<MeterPeriodEntity> {
        val only = meters.firstOrNull { it.meterNo == 1 }
        return if (count == 1 && periods.isEmpty() && only?.readingDay != null) {
            listOf(MeterPeriodEntity(deviceId = only.deviceId, meterNo = 1, startDay = BEGINNING, endDay = null))
        } else periods.filter { it.meterNo <= count }
    }

    /** Start of the bill cycle [today] falls in, repeating monthly from [readingDay]. */
    fun cycleStart(readingDay: LocalDate, today: LocalDate): LocalDate {
        var months = ChronoUnit.MONTHS.between(readingDay, today)
        // Counted from the original date each time, so a reading on the 31st does not drift to the 28th.
        while (readingDay.plusMonths(months) > today) months--
        while (readingDay.plusMonths(months + 1) <= today) months++
        return readingDay.plusMonths(months)
    }

    /** Days between [from] and [to] (both included) on which [meterNo] was in use. */
    private fun daysOf(meterNo: Int, periods: List<MeterPeriodEntity>, days: List<DailyEntity>, from: LocalDate, to: LocalDate): List<DailyEntity> {
        val own = periods.filter { it.meterNo == meterNo }
        return days.filter { d ->
            d.day >= from.toString() && d.day <= to.toString() && own.any { d.day >= it.startDay && d.day <= (it.endDay ?: FOREVER) }
        }
    }

    fun unitsBetween(meterNo: Int, periods: List<MeterPeriodEntity>, days: List<DailyEntity>, from: LocalDate, to: LocalDate): Double =
        daysOf(meterNo, periods, days, from, to).sumOf { it.kwh }

    /** Units counting towards the meter's bill: since the last reading, or else its current period. */
    fun bill(meter: MeterEntity, periods: List<MeterPeriodEntity>, days: List<DailyEntity>, today: LocalDate): BillUsage? {
        val own = periods.filter { it.meterNo == meter.meterNo }
        if (own.isEmpty()) return null
        val reading = meter.readingDay?.let(LocalDate::parse)
        if (reading == null) {
            val p = MeterTotal(meter.meterNo, own.sortedByDescending { it.startDay }.map { usage(it, days, today) }).current(today) ?: return null
            return BillUsage(p.kwh, LocalDate.parse(p.period.startDay), null, p.daysRecorded, p.daysElapsed, p.estimated, null)
        }
        val from = cycleStart(reading, today)
        val used = daysOf(meter.meterNo, own, days, from, today)
        val elapsed = generateSequence(from) { it.plusDays(1) }.takeWhile { it <= today }.count { d -> own.any { covers(it, d) } }
        val number = meter.readingUnits?.let { it + unitsBetween(meter.meterNo, own, days, reading, today) }
        val months = ChronoUnit.MONTHS.between(reading.withDayOfMonth(1), from.withDayOfMonth(1))
        return BillUsage(used.sumOf { it.kwh }, from, reading.plusMonths(months + 1), used.size, elapsed, used.any { it.source == Source.ESTIMATED }, number)
    }

    fun covers(p: MeterPeriodEntity, day: LocalDate): Boolean =
        p.startDay <= day.toString() && (p.endDay ?: FOREVER) >= day.toString()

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

    fun usage(p: MeterPeriodEntity, days: List<DailyEntity>, today: LocalDate): PeriodUsage {
        // ISO dates sort as text, so plain string comparison is date comparison.
        val last = minOf(p.endDay ?: today.toString(), today.toString())
        val inRange = days.filter { it.day >= p.startDay && it.day <= last }
        val elapsed = (ChronoUnit.DAYS.between(LocalDate.parse(p.startDay), LocalDate.parse(last)) + 1).coerceAtLeast(0)
        return PeriodUsage(
            p, inRange.sumOf { it.kwh }, inRange.map { it.day }.distinct().size, elapsed.toInt(),
            inRange.any { it.source == Source.ESTIMATED },
        )
    }

    /** The saved period that shares a day with [candidate], if any. A shared day would be counted twice. */
    fun overlapping(candidate: MeterPeriodEntity, existing: List<MeterPeriodEntity>): MeterPeriodEntity? =
        existing.filter { it.id != candidate.id }.sortedBy { it.startDay }.firstOrNull {
            candidate.startDay <= (it.endDay ?: FOREVER) && it.startDay <= (candidate.endDay ?: FOREVER)
        }

    /** Sensible first day for a new period: the day after the latest one ends, else today. */
    fun suggestedStart(existing: List<MeterPeriodEntity>, today: LocalDate): LocalDate {
        if (existing.isEmpty() || existing.any { it.endDay == null }) return today
        return LocalDate.parse(existing.maxOf { it.endDay!! }).plusDays(1)
    }

    const val BEGINNING = "2000-01-01"
    private const val FOREVER = "9999-12-31"
}
