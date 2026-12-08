package com.powerwatch.cloud

import com.powerwatch.data.DeviceEntity
import com.powerwatch.data.Repository
import com.powerwatch.tuya.DpProfile
import java.time.LocalDate
import java.time.ZoneId

data class SyncResult(val days: Int, val hours: Int, val calls: Int, val rows: Int, val throughMs: Long = 0L, val fromMs: Long = 0L)

/**
 * One-tap backfill: reads the energy counters' history from the Tuya cloud for the last week up to
 * the end of yesterday and fills in hours the app did not measure itself. Today stays live-only.
 */
class CloudSync(private val repo: Repository, private val client: TuyaCloudClient) {

    suspend fun run(device: DeviceEntity, syncedThrough: Long? = null, zone: ZoneId = ZoneId.systemDefault(), nowMs: Long = System.currentTimeMillis()): SyncResult {
        val today = LocalDate.ofInstant(java.time.Instant.ofEpochMilli(nowMs), zone)
        val toMs = today.atStartOfDay(zone).toInstant().toEpochMilli()
        val windowFrom = today.minusDays(RETENTION_DAYS.toLong()).atStartOfDay(zone).toInstant().toEpochMilli()
        val fromMs = deltaStart(windowFrom, toMs, syncedThrough, repo.hoursOnce(device.id, windowFrom, toMs).filter { it.source == com.powerwatch.data.Source.ESTIMATED }.minOfOrNull { it.hourTs })
        if (fromMs >= toMs) return SyncResult(0, 0, 0, 0, toMs, fromMs)
        // Start a little early so the first in-range hour has a counter value to diff against.
        val queryFrom = fromMs - LEAD_IN_MS
        val profile = DpProfile.fromJson(device.profileJson)

        val fwd = ArrayList<CounterRow>()
        val rev = ArrayList<CounterRow>()
        var lastKey: String? = null
        var pages = 0
        do {
            val q = linkedMapOf(
                "codes" to "${CloudBackfill.CODE_FORWARD},${CloudBackfill.CODE_REVERSE}",
                "start_time" to queryFrom.toString(),
                "end_time" to toMs.toString(),
                "size" to PAGE_SIZE.toString(),
            )
            lastKey?.let { q["last_row_key"] = it }
            val page = CloudBackfill.parsePage(client.get("/v1.0/iot-03/devices/${device.id}/report-logs", q))
            page.rows[CloudBackfill.CODE_FORWARD]?.let { fwd.addAll(it) }
            page.rows[CloudBackfill.CODE_REVERSE]?.let { rev.addAll(it) }
            lastKey = if (page.hasMore) page.lastRowKey else null
            pages++
        } while (lastKey != null && pages < MAX_PAGES)

        val fwdHours = CloudBackfill.hourly(fwd, profile.energyScale, fromMs, toMs, zone)
        val revHours = CloudBackfill.hourly(rev, profile.reverseEnergyScale, fromMs, toMs, zone)
        val written = repo.applyCloudHours(device.id, fwdHours, revHours, zone)
        val days = (fwdHours.keys + revHours.keys).map { java.time.Instant.ofEpochMilli(it).atZone(zone).toLocalDate() }.toSet().size
        return SyncResult(days, written, client.calls, fwd.size + rev.size, toMs, fromMs)
    }

    companion object {
        /**
         * Delta sync: after a first full sync only fetch from where data was last known good, or from
         * the oldest hour still marked estimated, whichever is earlier. Never earlier than the window.
         */
        fun deltaStart(windowFrom: Long, toMs: Long, syncedThrough: Long?, oldestEstimated: Long?): Long {
            if (syncedThrough == null || syncedThrough <= windowFrom) return windowFrom
            val start = minOf(syncedThrough, oldestEstimated ?: Long.MAX_VALUE)
            return start.coerceIn(windowFrom, toMs)
        }

        /** Tuya keeps device logs for about a week on the free tier. */
        const val RETENTION_DAYS = 7
        const val PAGE_SIZE = 100
        const val MAX_PAGES = 200
        const val LEAD_IN_MS = 6 * 3_600_000L
    }
}
