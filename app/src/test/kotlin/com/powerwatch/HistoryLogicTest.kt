package com.powerwatch

import com.powerwatch.data.ConnectionTracker
import com.powerwatch.data.DailyEntity
import com.powerwatch.data.HourlyEntity
import com.powerwatch.data.Ingest
import com.powerwatch.data.Insights
import com.powerwatch.data.LinkTiming
import com.powerwatch.data.SwitchTracker
import com.powerwatch.tuya.DpDecoder
import com.powerwatch.tuya.DpProfile
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.ZoneId
import java.time.ZonedDateTime

class HistoryLogicTest {
    private val utc = ZoneId.of("UTC")
    private fun t(h: Int, m: Int = 0) = ZonedDateTime.of(2026, 12, 8, h, m, 0, 0, utc).toInstant().toEpochMilli()

    @Test fun slices_normal_poll_stays_in_one_hour() {
        val s = Ingest.slices(t(10, 0), t(10, 1), 0.01, 0.0, utc)
        assertEquals(1, s.size)
        assertFalse(s[0].estimated)
        assertEquals(t(10), s[0].hourTs)
    }

    @Test fun slices_gap_spreads_proportionally_and_flags_estimated() {
        // 09:30 -> 12:30 = 3 h, 3.0 kWh. 30 min + 60 + 60 + 30 min.
        val s = Ingest.slices(t(9, 30), t(12, 30), 3.0, 0.3, utc)
        assertEquals(4, s.size)
        assertEquals(listOf(0.5, 1.0, 1.0, 0.5), s.map { it.fwdKwh })
        assertEquals(0.3, s.sumOf { it.revKwh }, 1e-9)
        assertTrue(s.all { it.estimated })
    }

    @Test fun slices_total_is_preserved() {
        val s = Ingest.slices(t(1, 7), t(20, 41), 4.37, 0.0, utc)
        assertEquals(4.37, s.sumOf { it.fwdKwh }, 1e-9)
    }

    @Test fun slices_across_midnight_land_on_both_days() {
        val prev = ZonedDateTime.of(2026, 12, 8, 23, 0, 0, 0, utc).toInstant().toEpochMilli()
        val now = ZonedDateTime.of(2026, 12, 9, 1, 0, 0, 0, utc).toInstant().toEpochMilli()
        val s = Ingest.slices(prev, now, 2.0, 0.0, utc)
        assertEquals(listOf("2026-12-08", "2026-12-09"), s.map { Ingest.dayKey(it.hourTs, utc) })
    }

    @Test fun slices_without_previous_or_energy_use_current_hour() {
        assertEquals(1, Ingest.slices(null, t(5), 1.0, 0.0, utc).size)
        assertEquals(1, Ingest.slices(t(1), t(5), 0.0, 0.0, utc).size)
    }

    @Test fun merge_hourly_accumulates_power_and_marks_estimated() {
        var h: HourlyEntity? = null
        h = Ingest.mergeHourly(h, "d", t(10), Ingest.Slice(t(10), 0.1, 0.0, false), 200.0)
        h = Ingest.mergeHourly(h, "d", t(10), Ingest.Slice(t(10), 0.2, 0.0, true), 400.0)
        assertEquals(0.3, h.kwh, 1e-9)
        assertEquals(300.0, h.avgPowerW, 1e-9)
        assertEquals(400.0, h.maxPowerW, 1e-9)
        assertEquals(com.powerwatch.data.Source.ESTIMATED, h.source)
    }

    @Test fun connection_goes_offline_only_after_grace_period() {
        val c = ConnectionTracker(online = true, startedAt = 0)
        c.onSuccess(10_000)
        assertNull(c.onFailure(30_000))
        assertEquals(ConnectionTracker.Change.WENT_OFFLINE, c.onFailure(60_000))
        assertNull(c.onFailure(90_000)) // no duplicate alert
        assertEquals(ConnectionTracker.Change.CAME_ONLINE, c.onSuccess(100_000))
        assertNull(c.onSuccess(101_000))
    }

    @Test fun power_cut_is_confirmed_by_first_failed_reconnect() {
        val c = ConnectionTracker(online = true, startedAt = 0, offlineAfterMs = LinkTiming.SILENT_MS)
        c.onSuccess(10_000) // last frame received; link declared silent just after 25 s, reconnect fails
        assertEquals(ConnectionTracker.Change.WENT_OFFLINE, c.onFailure(25_100))
    }

    @Test fun retries_are_fast_until_offline_then_capped() {
        assertEquals(2_000L, LinkTiming.retryDelayMs(5, offline = false))
        assertEquals(5_000L, LinkTiming.retryDelayMs(1, offline = true))
        assertEquals(15_000L, LinkTiming.retryDelayMs(50, offline = true))
    }

    @Test fun connection_unknown_start_does_not_alert_on_first_success() {
        val c = ConnectionTracker(online = null, startedAt = 0)
        assertNull(c.onSuccess(5_000))
    }

    @Test fun connection_seeded_offline_alerts_when_it_returns() {
        val c = ConnectionTracker(online = false, startedAt = 0)
        assertNull(c.onFailure(100_000))
        assertEquals(ConnectionTracker.Change.CAME_ONLINE, c.onSuccess(120_000))
    }

    @Test fun switch_reports_flips_only() {
        val s = SwitchTracker(true)
        assertNull(s.update(true))
        assertEquals(false, s.update(false))
        assertNull(s.update(false))
        assertEquals(true, s.update(true))
        assertNull(s.update(null))
    }

    @Test fun switch_unknown_start_is_silent() {
        val s = SwitchTracker(null)
        assertNull(s.update(true))
        assertEquals(false, s.update(false))
    }

    @Test fun insights_merges_adjacent_high_hours_and_ranks() {
        fun h(hour: Int, kwh: Double) = HourlyEntity("d", t(hour), kwh, maxPowerW = kwh * 1000)
        val hours = listOf(h(1, 0.1), h(2, 0.1), h(3, 0.1), h(4, 0.1), h(18, 1.0), h(19, 1.2), h(20, 0.9), h(22, 1.1))
        val days = listOf(DailyEntity("d", "2026-12-08", 4.6, 1200.0))
        val sum = Insights.summarize(hours, days)
        assertEquals(2, sum.periods.size)
        assertEquals(t(18), sum.periods[0].startTs)
        assertEquals(t(21), sum.periods[0].endTs)
        assertEquals(3.1, sum.periods[0].kwh, 1e-9)
        assertEquals(t(22), sum.periods[1].startTs)
        assertEquals("2026-12-08", sum.busiestDay?.day)
    }

    @Test fun insights_empty_is_safe() {
        val s = Insights.summarize(emptyList(), emptyList())
        assertTrue(s.periods.isEmpty())
        assertNull(s.busiestDay)
    }

    @Test fun decoder_reads_reverse_energy_and_power_factor() {
        val dps = mapOf<String, Any?>("6" to "CPEAEFkAACI=", "1" to 26057, "110" to 101, "16" to true)
        val s = DpDecoder.decode(dps, DpProfile())
        assertEquals(1.01, s.reverseKwh!!, 1e-9)
        assertEquals(260.57, s.energyKwh!!, 1e-9)
        val pf = s.powerFactor!!
        assertEquals(34.0 / (228.9 * 4.185), pf, 1e-3)
    }

    @Test fun power_factor_null_without_current_and_clamped() {
        val s = com.powerwatch.tuya.PowerSample(100.0, 0.0, 230.0, null, null)
        assertNull(s.powerFactor)
        val over = com.powerwatch.tuya.PowerSample(500.0, 1.0, 230.0, null, null)
        assertEquals(1.0, over.powerFactor!!, 0.0)
    }

    @Test fun old_profile_json_gets_default_reverse_dp() {
        val p = DpProfile.fromJson("{\"phaseDp\":6,\"energyDp\":1,\"energyScale\":100}")
        assertEquals(110, p.reverseEnergyDp)
    }
}
