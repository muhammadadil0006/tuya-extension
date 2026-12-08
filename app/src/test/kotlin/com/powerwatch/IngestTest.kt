package com.powerwatch

import com.powerwatch.data.DailyEntity
import com.powerwatch.data.Ingest
import com.powerwatch.data.MinuteEntity
import com.powerwatch.service.DeviceStatus
import com.powerwatch.service.NotificationText
import com.powerwatch.ui.ChartPoint
import com.powerwatch.ui.niceCeil
import com.powerwatch.ui.segments
import com.powerwatch.util.Format
import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.ZoneId

class IngestTest {

    @Test fun energy_delta_normal() = assertEquals(0.03, Ingest.energyDelta(260.45, 260.48), 1e-9)

    @Test fun energy_delta_first_sample_is_zero() = assertEquals(0.0, Ingest.energyDelta(null, 260.45), 0.0)

    @Test fun energy_delta_counter_reset_never_negative() = assertEquals(0.0, Ingest.energyDelta(260.45, 0.10), 0.0)

    @Test fun energy_delta_absurd_jump_ignored() = assertEquals(0.0, Ingest.energyDelta(1.0, 99999.0), 0.0)

    @Test fun energy_delta_missing_counter_is_zero() = assertEquals(0.0, Ingest.energyDelta(5.0, null), 0.0)

    @Test fun minute_bucket_floors_to_minute() {
        assertEquals(1_700_000_040_000L, Ingest.minuteBucket(1_700_000_059_999L))
        assertEquals(60_000L, Ingest.minuteBucket(60_000L))
    }

    @Test fun minute_merge_averages_and_tracks_max() {
        var m: MinuteEntity? = null
        for (p in listOf(100.0, 300.0, 200.0)) m = Ingest.mergeMinute(m, "d", 0, p)
        assertEquals(200.0, m!!.avgPowerW, 1e-9)
        assertEquals(300.0, m.maxPowerW, 1e-9)
        assertEquals(3, m.samples)
    }

    @Test fun daily_merge_accumulates_and_keeps_peak() {
        var d: DailyEntity? = null
        d = Ingest.mergeDaily(d, "x", "2026-12-08", 0.02, 250.0)
        d = Ingest.mergeDaily(d, "x", "2026-12-08", 0.03, 900.0)
        d = Ingest.mergeDaily(d, "x", "2026-12-08", 0.01, 100.0)
        assertEquals(0.06, d.kwh, 1e-9)
        assertEquals(900.0, d.peakW, 1e-9)
    }

    @Test fun day_key_uses_local_zone() {
        // 2026-12-08 22:30 UTC is already 2026-12-09 in Karachi (UTC+5).
        val ts = java.time.Instant.parse("2026-12-08T22:30:00Z").toEpochMilli()
        assertEquals("2026-12-08", Ingest.dayKey(ts, ZoneId.of("UTC")))
        assertEquals("2026-12-09", Ingest.dayKey(ts, ZoneId.of("Asia/Karachi")))
    }
}

class PresentationTest {

    @Test fun power_formatting() {
        assertEquals("265 W", Format.power(265.0))
        assertEquals("1.25 kW", Format.power(1250.0))
        assertEquals("—", Format.power(null))
    }

    @Test fun month_label() = assertEquals("Dec 2026", Format.month("2026-12"))

    @Test fun single_device_notification() {
        val c = NotificationText.build(listOf(DeviceStatus("Main breaker", 265.0, 1.942, 224.8, 3.2, true, 1L)))
        assertEquals("Main breaker", c.title)
        assertEquals("265 W · 1.94 A · 225 V  |  Today 3.20 kWh", c.text)
    }

    @Test fun offline_notification_shows_last_value() {
        val c = NotificationText.build(listOf(DeviceStatus("Main breaker", 265.0, null, null, null, false, 5L))) { "12:18" }
        assertEquals("Offline · last 265 W at 12:18", c.text)
    }

    @Test fun multi_device_notification_sums_online_devices() {
        val c = NotificationText.build(
            listOf(
                DeviceStatus("A", 200.0, null, null, null, true, 1L),
                DeviceStatus("B", 300.0, null, null, null, true, 1L),
                DeviceStatus("C", 999.0, null, null, null, false, 1L),
            )
        )
        assertEquals("Total 500 W · 3 devices", c.title)
    }

    @Test fun no_devices_notification() = assertEquals("No devices added", NotificationText.build(emptyList()).text)

    @Test fun chart_segments_break_on_gaps() {
        val pts = listOf(0L, 30_000L, 60_000L, 600_000L, 630_000L).map { ChartPoint(it, 1.0) }
        val segs = segments(pts, 75_000L)
        assertEquals(listOf(3, 2), segs.map { it.size })
    }

    @Test fun nice_ceil_rounds_up() {
        assertEquals(100.0, niceCeil(0.0), 0.0)
        assertEquals(500.0, niceCeil(265.0), 0.0)
        assertEquals(1000.0, niceCeil(501.0), 0.0)
        assertEquals(15000.0, niceCeil(11000.0), 0.0)
    }
}
