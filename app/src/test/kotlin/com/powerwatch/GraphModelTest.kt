package com.powerwatch

import com.powerwatch.data.DailyEntity
import com.powerwatch.data.HourlyEntity
import com.powerwatch.data.Source
import com.powerwatch.ui.GraphMode
import com.powerwatch.ui.GraphModel
import com.powerwatch.ui.GraphWindow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneId

class GraphModelTest {
    private val utc = ZoneId.of("UTC")
    private val today = LocalDate.of(2026, 12, 8) // a Tuesday

    @Test fun week_runs_monday_to_sunday() {
        val w = GraphWindow.of(GraphMode.WEEK, 0, today)
        assertEquals(LocalDate.of(2026, 12, 7), w.from)
        assertEquals(LocalDate.of(2026, 12, 13), w.to)
        assertEquals("This week", w.title)
        assertFalse(w.canGoForward)
    }

    @Test fun previous_week_title_shows_range_and_can_go_forward() {
        val w = GraphWindow.of(GraphMode.WEEK, -1, today)
        assertEquals(LocalDate.of(2026, 11, 30), w.from)
        assertTrue(w.canGoForward)
        assertTrue(w.title.contains("–"))
    }

    @Test fun month_window_covers_whole_month() {
        val w = GraphWindow.of(GraphMode.MONTH, -1, today)
        assertEquals(LocalDate.of(2026, 11, 1), w.from)
        assertEquals(LocalDate.of(2026, 11, 30), w.to)
    }

    @Test fun day_titles() {
        assertEquals("Today", GraphWindow.of(GraphMode.DAY, 0, today).title)
        assertEquals("Yesterday", GraphWindow.of(GraphMode.DAY, -1, today).title)
    }

    @Test fun hour_bars_has_24_slots_and_fills_gaps_with_zero() {
        val start = today.atStartOfDay(utc).toInstant().toEpochMilli()
        val rows = listOf(
            HourlyEntity("d", start + 14 * 3_600_000L, 0.34, sumPowerW = 680.0, maxPowerW = 410.0, samples = 2),
            HourlyEntity("d", start + 3 * 3_600_000L, 0.1, source = Source.ESTIMATED),
        )
        val bars = GraphModel.hourBars(today, rows, utc)
        assertEquals(24, bars.size)
        assertEquals(0.34, bars[14].value, 1e-9)
        assertTrue(bars[14].caption.contains("avg 340 W"))
        assertTrue(bars[3].estimated)
        assertEquals(0.0, bars[5].value, 0.0)
    }

    @Test fun day_bars_week_labels_and_month_count() {
        val wk = GraphWindow.of(GraphMode.WEEK, 0, today)
        val bars = GraphModel.dayBars(wk, listOf(DailyEntity("d", "2026-12-08", 4.2, 1200.0, reverseKwh = 0.5)))
        assertEquals(7, bars.size)
        assertEquals(4.2, bars[1].value, 1e-9)
        assertTrue(bars[1].caption.contains("reverse"))
        assertEquals(30, GraphModel.dayBars(GraphWindow.of(GraphMode.MONTH, -1, today), emptyList()).size)
    }

    @Test fun nice_ceiling() {
        assertEquals(0.5, GraphModel.niceKwhCeil(0.34), 0.0)
        assertEquals(5.0, GraphModel.niceKwhCeil(4.2), 0.0)
        assertEquals(0.1, GraphModel.niceKwhCeil(0.0), 0.0)
    }
}
