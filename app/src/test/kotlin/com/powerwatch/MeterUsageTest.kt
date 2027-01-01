package com.powerwatch

import com.powerwatch.data.DailyEntity
import com.powerwatch.data.DailyReport
import com.powerwatch.data.DeviceEntity
import com.powerwatch.data.HourlyEntity
import com.powerwatch.data.Ingest
import com.powerwatch.data.MeterEntity
import com.powerwatch.data.MeterPeriodEntity
import com.powerwatch.data.MeterUsage
import com.powerwatch.data.Source
import com.powerwatch.data.UnitLevel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

class MeterUsageTest {
    private val today = LocalDate.parse("2026-12-20")
    private fun p(id: Long, meter: Int, start: String, end: String?) = MeterPeriodEntity(id, "d", meter, start, end)
    private val days = (1..20).map { DailyEntity("d", "2026-12-%02d".format(it), 2.0, 0.0) }

    @Test fun splits_days_between_meters_inclusive_without_double_counting() {
        val t = MeterUsage.totals(2, listOf(p(1, 1, "2026-12-01", "2026-12-15"), p(2, 2, "2026-12-16", null)), days, today)
        assertEquals(30.0, t[0].kwh, 1e-9)
        assertEquals(10.0, t[1].kwh, 1e-9)
        assertEquals(days.sumOf { it.kwh }, t.sumOf { it.kwh }, 1e-9)
    }

    @Test fun meter_sums_all_its_periods_and_unset_meter_is_empty() {
        val t = MeterUsage.totals(3, listOf(p(1, 1, "2026-12-01", "2026-12-02"), p(2, 1, "2026-12-10", "2026-12-10")), days, today)
        assertEquals(6.0, t[0].kwh, 1e-9)
        assertEquals(3, t.size)
        assertTrue(t[1].periods.isEmpty())
    }

    @Test fun reports_missing_days_and_future_periods() {
        val t = MeterUsage.totals(1, listOf(p(1, 1, "2026-11-29", "2026-12-02"), p(2, 1, "2026-12-25", null)), days, today)
        val (future, old) = t[0].periods
        assertEquals(0, future.daysElapsed)
        assertEquals(0.0, future.kwh, 0.0)
        assertEquals(4, old.daysElapsed)
        assertEquals(2, old.daysRecorded)
    }

    @Test fun overlap_detects_shared_day_open_ends_and_ignores_itself() {
        val saved = listOf(p(1, 1, "2026-12-01", "2026-12-15"))
        assertEquals(1L, MeterUsage.overlapping(p(0, 2, "2026-12-15", null), saved)?.id)
        assertNull(MeterUsage.overlapping(p(0, 2, "2026-12-16", null), saved))
        assertNull(MeterUsage.overlapping(p(1, 1, "2026-12-02", "2026-12-20"), saved))
        assertEquals(2L, MeterUsage.overlapping(p(0, 1, "2027-01-05", "2027-01-06"), listOf(p(2, 2, "2026-12-16", null)))?.id)
    }

    @Test fun level_follows_thresholds_and_skips_empty_ones() {
        val m = MeterEntity("d", 1)
        assertEquals(listOf(0, 1, 1, 2, 3), listOf(149.99, 150.0, 179.9, 180.0, 200.0).map { MeterUsage.level(it, m) })
        assertEquals(UnitLevel.SOFT, MeterUsage.level(500.0, m.copy(alarmUnits = null, limitUnits = null)))
        assertEquals(UnitLevel.NONE, MeterUsage.level(500.0, m.copy(softUnits = null, alarmUnits = null, limitUnits = null)))
    }

    @Test fun thresholds_must_rise() {
        assertTrue(MeterUsage.thresholdsInOrder(150, 180, 200))
        assertTrue(MeterUsage.thresholdsInOrder(null, null, 200))
        assertTrue(MeterUsage.thresholdsInOrder(null, null, null))
        assertEquals(false, MeterUsage.thresholdsInOrder(150, null, 150))
        assertEquals(false, MeterUsage.thresholdsInOrder(0, 180, 200))
    }

    @Test fun current_period_is_the_one_running_today() {
        val t = MeterUsage.totals(1, listOf(p(1, 1, "2026-12-01", "2026-12-05"), p(2, 1, "2026-12-18", null), p(3, 1, "2027-01-10", null)), days, today)
        assertEquals(2L, t[0].current(today)?.period?.id)
    }

    @Test fun cycle_repeats_monthly_without_drifting() {
        fun c(reading: String, now: String) = MeterUsage.cycleStart(LocalDate.parse(reading), LocalDate.parse(now)).toString()
        assertEquals("2026-12-05", c("2026-12-05", "2026-12-05"))
        assertEquals("2026-12-05", c("2026-10-05", "2027-01-04"))
        assertEquals("2027-01-05", c("2026-10-05", "2027-01-05"))
        assertEquals("2027-02-28", c("2026-12-31", "2027-03-30"))
        assertEquals("2027-03-31", c("2026-12-31", "2027-03-31"))
    }

    @Test fun bill_counts_only_this_meters_days_since_the_reading() {
        val periods = listOf(p(1, 1, "2026-11-20", "2026-12-12"), p(2, 2, "2026-12-13", "2026-12-17"), p(3, 1, "2026-12-18", null))
        val b = MeterUsage.bill(MeterEntity("d", 1, readingDay = "2026-12-10", readingUnits = 5000.0), periods, days, today)!!
        assertEquals(12.0, b.kwh, 1e-9) // 10-12 and 18-20 Dec
        assertEquals(6, b.daysElapsed)
        assertEquals(5012.0, b.meterNumber!!, 1e-9)
        assertEquals("2027-01-10", b.nextReading.toString())
    }

    @Test fun single_meter_with_reading_needs_no_dates() {
        val m = MeterEntity("d", 1, readingDay = "2026-12-16")
        val b = MeterUsage.bill(m, MeterUsage.effective(1, listOf(m), emptyList()), days, today)!!
        assertEquals(10.0, b.kwh, 1e-9)
        assertTrue(MeterUsage.effective(2, listOf(m), emptyList()).isEmpty())
    }

    @Test fun report_has_totals_and_escapes_names() {
        val device = DeviceEntity("d", "A <b> & co", "", "", "3.5", "{}", createdAt = 0, meterCount = 2)
        val meters = listOf(MeterEntity("d", 1, referenceId = "R-1", readingDay = "2026-12-05"), MeterEntity("d", 2))
        val r = DailyReport.build(device, meters, listOf(p(1, 1, "2026-12-01", "2026-12-15"), p(2, 2, "2026-12-16", null)), days, today, null)
        assertEquals(40.0, r.monthKwh, 1e-9)
        assertEquals(2, r.activeMeter)
        assertEquals(listOf(30.0, 10.0), r.meters.map { it.monthKwh })
        assertEquals(22.0, r.meters[0].bill!!.kwh, 1e-9)
        val html = DailyReport.html(listOf(r), today)
        assertTrue(html.contains("A &lt;b&gt; &amp; co"))
        assertTrue(!html.contains("A <b>"))
        java.io.File("build/report-preview.html").writeText(html)
    }

    @Test fun suggested_start_follows_last_end() {
        assertEquals(LocalDate.parse("2026-12-16"), MeterUsage.suggestedStart(listOf(p(1, 1, "2026-12-01", "2026-12-15")), today))
        assertEquals(today, MeterUsage.suggestedStart(emptyList(), today))
    }

    @Test fun gap_energy_skips_hours_the_cloud_already_filled() {
        val h = 3_600_000L
        val slices = (0..3).map { Ingest.Slice(it * h, 1.0, 0.0, true) }
        val cloud = mapOf(1 * h to HourlyEntity("d", h, 2.5, source = Source.CLOUD))
        val out = Ingest.aroundCloud(slices, cloud)
        assertEquals(listOf(0L, 2 * h, 3 * h), out.map { it.hourTs })
        assertEquals(4.0, out.sumOf { it.fwdKwh } + 2.5, 1e-9)
    }

    @Test fun gap_energy_never_goes_negative_and_is_unchanged_without_cloud() {
        val slices = listOf(Ingest.Slice(0, 1.0, 0.0, true), Ingest.Slice(3_600_000, 1.0, 0.0, true))
        assertEquals(slices, Ingest.aroundCloud(slices, emptyMap()))
        val out = Ingest.aroundCloud(slices, mapOf(0L to HourlyEntity("d", 0, 2.05, source = Source.CLOUD)))
        assertEquals(0.0, out.single().fwdKwh, 0.0)
    }
}
