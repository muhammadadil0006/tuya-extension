package com.powerwatch.data

import java.time.Instant
import java.time.ZoneId

/** A run of consecutive hours with above-average use. */
data class HighPeriod(val startTs: Long, val endTs: Long, val kwh: Double, val peakW: Double)

data class UsageSummary(
    val periods: List<HighPeriod>,
    val busiestDay: DailyEntity?,
    val totalKwh: Double,
)

object Insights {
    private const val HOUR = 3_600_000L

    /**
     * Picks out when usage was high: hours well above the average hour are merged into periods
     * and the biggest few are returned. "High" means 1.5x the mean of hours that used anything.
     */
    fun summarize(hours: List<HourlyEntity>, days: List<DailyEntity>, maxPeriods: Int = 3): UsageSummary {
        val used = hours.filter { it.kwh > 0.0 }
        val total = days.sumOf { it.kwh }.takeIf { days.isNotEmpty() } ?: hours.sumOf { it.kwh }
        val busiest = days.maxByOrNull { it.kwh }?.takeIf { it.kwh > 0.0 }
        if (used.isEmpty()) return UsageSummary(emptyList(), busiest, total)
        val threshold = used.sumOf { it.kwh } / used.size * 1.5
        val high = used.filter { it.kwh >= threshold }.sortedBy { it.hourTs }
        val periods = ArrayList<HighPeriod>()
        var run = ArrayList<HourlyEntity>()
        fun flush() {
            if (run.isEmpty()) return
            periods.add(HighPeriod(run.first().hourTs, run.last().hourTs + HOUR, run.sumOf { it.kwh }, run.maxOf { it.maxPowerW }))
            run = ArrayList()
        }
        for (h in high) {
            if (run.isNotEmpty() && h.hourTs != run.last().hourTs + HOUR) flush()
            run.add(h)
        }
        flush()
        return UsageSummary(periods.sortedByDescending { it.kwh }.take(maxPeriods), busiest, total)
    }

    fun hourOfDay(ts: Long, zone: ZoneId): Int = Instant.ofEpochMilli(ts).atZone(zone).hour
}
