package com.powerwatch

import com.powerwatch.data.DailyEntity
import com.powerwatch.data.DailyReport
import com.powerwatch.data.DeviceEntity
import com.powerwatch.data.HourlyEntity
import com.powerwatch.data.Ingest
import com.powerwatch.data.MeterEntity
import com.powerwatch.data.MeterUsage
import com.powerwatch.data.Source
import com.powerwatch.data.UnitLevel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneOffset
import com.powerwatch.util.Format

class MeterUsageTest {
    private val today = LocalDate.parse("2027-01-01")
    private fun d(s: String) = LocalDate.parse(s)
    private val days = generateSequence(d("2026-11-25")) { it.plusDays(1) }.takeWhile { it <= today }.map { DailyEntity("d", it.toString(), 2.0, 0.0) }.toList()
    private val one = MeterEntity("d", 1, onDay = 10, offDay = 25, readDay = 11)
    private val two = MeterEntity("d", 2, onDay = 25, offDay = 10, readDay = 11)
    private fun usage(count: Int, vararg m: MeterEntity, at: String = "2027-01-01T12:00", hours: List<HourlyEntity> = emptyList(), daily: List<DailyEntity> = days) =
        MeterUsage(count, m.toList(), daily, hours, LocalDateTime.parse(at), ZoneOffset.UTC)
    private val both = usage(2, one, two)

    @Test fun cycle_runs_from_reading_to_reading_and_counts_only_own_days() {
        val c1 = both.current(one)!!
        assertEquals("2026-12-11" to "2027-01-11", c1.from.toString() to c1.until.toString())
        assertEquals(28.0, c1.kwh, 1e-9) // 11-24 Dec; the off day goes to meter 2
        assertEquals(listOf("11 Dec – 24 Dec", "10 Jan"), c1.inUse.map { Format.stretch(it.first, it.second) })
        val c2 = both.current(two)!!
        assertEquals(16.0, c2.kwh, 1e-9) // 25 Dec - 1 Jan
        assertEquals(8, c2.daysElapsed)
    }

    @Test fun every_hour_belongs_to_exactly_one_meter() {
        for ((a, b) in listOf(10 to 25, 1 to 31, 30 to 31, 31 to 1, 29 to 5)) {
            val x = one.copy(onDay = a, offDay = b, onMinute = 600, offMinute = 1080)
            val u = usage(2, x)
            val y = u.counterpart(x)!!
            generateSequence(LocalDateTime.parse("2027-01-01T00:00")) { it.plusHours(1) }.takeWhile { it.year < 2029 }.forEach {
                assertTrue("$a-$b $it", u.inUse(x, it) != u.inUse(y, it))
            }
        }
    }

    @Test fun past_cycles_are_listed_newest_first_and_add_up_to_everything_recorded() {
        val all = both.cycles(one) + both.cycles(two)
        assertEquals(days.sumOf { it.kwh }, all.sumOf { it.kwh }, 1e-9)
        assertEquals(listOf("2026-12-11", "2026-11-11"), both.cycles(one).map { it.from.toString() })
        assertEquals(listOf("2026-12-10"), both.cycles(one)[1].days.map { it.day })
    }

    @Test fun shows_when_an_unused_meter_is_next_on() {
        assertEquals(2, both.activeMeter()!!.meterNo)
        assertEquals("2027-01-10T00:00", both.nextOn(one).toString())
        assertEquals(1, usage(2, one, two, at = "2027-01-10T00:00").activeMeter()!!.meterNo)
        val later = one.copy(onDay = 20, readDay = 26)
        assertEquals(0, usage(2, later).current(later)!!.daysElapsed)
        assertEquals("10 Jan, 6:00 PM", Format.moment(usage(2, one).nextOn(one.copy(onMinute = 1080))!!))
    }

    @Test fun next_cycle_starts_by_itself() {
        assertEquals("2026-12-11", MeterUsage.cycleStart(11, d("2027-01-10")).toString())
        assertEquals("2027-01-11", MeterUsage.cycleStart(11, d("2027-01-11")).toString())
        assertEquals("2027-02-28", MeterUsage.cycleStart(31, d("2027-03-30")).toString())
        assertEquals("2027-03-31", MeterUsage.cycleStart(31, d("2027-03-31")).toString())
    }

    @Test fun without_a_reading_day_the_cycle_follows_the_switch_on_day() {
        val c = both.current(one.copy(readDay = null))!!
        assertEquals("2026-12-10" to "2027-01-10", c.from.toString() to c.until.toString())
        assertEquals(30.0, c.kwh, 1e-9)
    }

    @Test fun one_meter_needs_only_a_reading_day_but_several_need_switch_days() {
        val m = MeterEntity("d", 1, readDay = 11)
        assertEquals(44.0, usage(1, m).current(m)!!.kwh, 1e-9)
        assertNull(usage(2, m).current(m))
        assertNull(usage(1).current(MeterEntity("d", 1)))
    }

    @Test fun second_meter_follows_the_first() {
        val o = usage(2, one).counterpart(one)!!
        assertEquals(listOf(2, 25, 10, 11), listOf(o.meterNo, o.onDay, o.offDay, o.readDay))
        assertNull(both.counterpart(one))
        assertEquals(20, both.counterpart(one.copy(offDay = 20))!!.onDay)
    }

    @Test fun clash_finds_shared_days() {
        val three = usage(3, one, two)
        assertNull(three.clash(one))
        assertEquals(2, three.clash(one.copy(offDay = 26))!!.meterNo)
        assertEquals(2, three.clash(one.copy(offMinute = 60))!!.meterNo)
        assertEquals(1, usage(3, one, two).clash(two.copy(meterNo = 3, onDay = 12, offDay = 14))!!.meterNo)
    }

    @Test fun meter_number_adds_own_units_since_it_was_noted() {
        assertEquals(1028.0, both.meterNumber(one.copy(readingDay = "2026-12-11", readingUnits = 1000.0))!!, 1e-9)
        assertNull(both.meterNumber(one))
    }

    @Test fun switch_day_is_split_at_the_switch_time_by_recorded_hours() {
        val a = one.copy(offMinute = 18 * 60 + 30); val b = two.copy(onMinute = 18 * 60 + 30)
        val start = LocalDateTime.parse("2026-12-25T00:00").toInstant(ZoneOffset.UTC).toEpochMilli()
        // 1.0 before 18:00, 0.4 during 18:00-19:00, 0.6 after
        val hours = mapOf(5 to 1.0, 18 to 0.4, 22 to 0.6).map { (h, kwh) -> HourlyEntity("d", start + h * 3_600_000L, kwh) }
        val u = usage(2, a, b, hours = hours)
        assertEquals(28.0 + 1.2, u.current(a)!!.kwh, 1e-9)
        assertEquals(16.0 - 1.2, u.current(b)!!.kwh, 1e-9)
        assertEquals("11 Dec – 25 Dec, 6:30 PM", u.current(a)!!.inUse.first().let { Format.stretch(it.first, it.second) })
        // No hours recorded: split by time instead.
        assertEquals(28.0 + 2.0 * 1110 / 1440, usage(2, a, b).current(a)!!.kwh, 1e-9)
        assertEquals(listOf(25), MeterUsage.splitDays(listOf(a, b)))
    }

    @Test fun switching_today_only_looks_at_the_time_so_far() {
        val a = one.copy(onDay = 10, offDay = 1, offMinute = 600, readDay = 1); val b = two.copy(onDay = 1, onMinute = 600, offDay = 10, readDay = 1)
        val at9 = usage(2, a, b, at = "2027-01-01T09:00")
        assertEquals(2.0, at9.current(a)!!.kwh, 1e-9)
        assertEquals(0, at9.current(b)!!.daysElapsed)
        val at1020 = usage(2, a, b, at = "2027-01-01T10:19")
        assertEquals(2.0, at1020.current(a)!!.kwh + at1020.current(b)!!.kwh, 1e-9)
        assertEquals(2.0 * 20 / 620, at1020.current(b)!!.kwh, 1e-9)
    }

    @Test fun ordinals() = assertEquals("1st 2nd 3rd 11th 12th 21st 31st", listOf(1, 2, 3, 11, 12, 21, 31).joinToString(" ") { Format.ordinal(it) })

    @Test fun report_has_totals_and_escapes_names() {
        val device = DeviceEntity("d", "A <b> & co", "", "", "3.5", "{}", createdAt = 0, meterCount = 2)
        val r = DailyReport.build(device, listOf(one.copy(referenceId = "R-1"), two), both, days, today, null)
        assertEquals(2, r.activeMeter)
        assertEquals(listOf(0.0, 2.0), r.meters.map { it.monthKwh })
        assertEquals(listOf(28.0, 16.0), r.meters.map { it.cycle!!.kwh })
        val html = DailyReport.html(listOf(r), today)
        assertTrue(html.contains("A &lt;b&gt; &amp; co"))
        assertTrue(html.contains("Cycle 11 Dec – 11 Jan"))
        assertTrue(!html.contains("A <b>"))
        java.io.File("build/report-preview.html").writeText(html)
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
