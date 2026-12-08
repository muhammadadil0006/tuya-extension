package com.powerwatch.cloud

import com.powerwatch.data.Ingest
import org.json.JSONObject
import java.time.ZoneId

/** One logged value of an energy counter. [raw] is the unscaled integer the device reports. */
data class CounterRow(val ts: Long, val raw: Double)

data class LogPage(val rows: Map<String, List<CounterRow>>, val hasMore: Boolean, val lastRowKey: String?)

/** Pure logic for turning Tuya device-log counter ticks into per-hour energy. */
object CloudBackfill {
    const val CODE_FORWARD = "total_forward_energy"
    const val CODE_REVERSE = "reverse_energy_total"

    /** Reads `result.logs[]`, grouping rows by code. Tolerates a missing/empty result. */
    fun parsePage(json: JSONObject): LogPage {
        val result = json.optJSONObject("result") ?: return LogPage(emptyMap(), false, null)
        val arr = result.optJSONArray("logs") ?: result.optJSONArray("list")
        val out = HashMap<String, MutableList<CounterRow>>()
        if (arr != null) {
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                val v = o.optString("value").toDoubleOrNull() ?: continue
                out.getOrPut(o.optString("code")) { ArrayList() }.add(CounterRow(o.optLong("event_time"), v))
            }
        }
        val key = result.optString("last_row_key").takeIf { it.isNotEmpty() && !result.isNull("last_row_key") }
        return LogPage(out, result.optBoolean("has_more", false), key)
    }

    /**
     * kWh used per local hour inside [fromMs, toMs), from counter ticks. Energy between two ticks
     * is spread across the hours between them, so an hour is accurate to about one counter step.
     * Counter resets and absurd jumps are skipped. Hours covered by the data but with no use are 0.
     */
    fun hourly(rows: List<CounterRow>, scale: Double, fromMs: Long, toMs: Long, zone: ZoneId): Map<Long, Double> {
        val series = rows.sortedBy { it.ts }.distinctBy { it.ts }
        val out = java.util.TreeMap<Long, Double>()
        for (i in 1 until series.size) {
            val a = series[i - 1]
            val b = series[i]
            val kwh = Ingest.energyDelta(a.raw / scale, b.raw / scale)
            if (b.ts <= a.ts) continue
            for (sl in Ingest.spread(a.ts, b.ts, kwh, 0.0, zone)) {
                if (sl.hourTs < fromMs || sl.hourTs >= toMs) continue
                out[sl.hourTs] = (out[sl.hourTs] ?: 0.0) + sl.fwdKwh
            }
        }
        return out
    }
}
