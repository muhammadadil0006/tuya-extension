package com.powerwatch.data

import java.time.Instant
import java.time.ZoneId
import java.time.temporal.ChronoUnit

/** Pure helpers for turning raw samples into rollups. Kept free of I/O so they are easy to test. */
object Ingest {

    /**
     * Energy used since the previous counter value. A counter that goes backwards (device reset,
     * re-pairing) yields 0 and becomes the new baseline; absurd jumps are ignored the same way.
     */
    fun energyDelta(prev: Double?, now: Double?, maxPlausibleKwh: Double = 500.0): Double {
        if (prev == null || now == null) return 0.0
        val d = now - prev
        return if (d < 0 || d > maxPlausibleKwh) 0.0 else d
    }

    fun minuteBucket(ts: Long): Long = ts - Math.floorMod(ts, 60_000L)

    fun dayKey(ts: Long, zone: ZoneId): String =
        Instant.ofEpochMilli(ts).atZone(zone).toLocalDate().toString()

    fun mergeMinute(existing: MinuteEntity?, deviceId: String, minuteTs: Long, powerW: Double): MinuteEntity =
        if (existing == null) MinuteEntity(deviceId, minuteTs, powerW, powerW, 1)
        else existing.copy(
            sumPowerW = existing.sumPowerW + powerW,
            maxPowerW = maxOf(existing.maxPowerW, powerW),
            samples = existing.samples + 1,
        )

    fun mergeDaily(existing: DailyEntity?, deviceId: String, day: String, deltaKwh: Double, powerW: Double?): DailyEntity =
        DailyEntity(
            deviceId = deviceId,
            day = day,
            kwh = (existing?.kwh ?: 0.0) + deltaKwh,
            peakW = maxOf(existing?.peakW ?: 0.0, powerW ?: 0.0),
        )

    /** Gaps longer than this between two counter reads are treated as "monitoring was off". */
    const val GAP_MS = 10 * 60_000L
    private const val MAX_SPREAD_MS = 31L * 24 * 3_600_000L

    fun hourBucket(ts: Long, zone: ZoneId): Long =
        Instant.ofEpochMilli(ts).atZone(zone).truncatedTo(ChronoUnit.HOURS).toInstant().toEpochMilli()

    private fun nextHour(hourTs: Long, zone: ZoneId): Long =
        Instant.ofEpochMilli(hourTs).atZone(zone).plusHours(1).truncatedTo(ChronoUnit.HOURS).toInstant().toEpochMilli()

    /** Energy attributed to one local hour. [estimated] is true when it was spread over a gap. */
    data class Slice(val hourTs: Long, val fwdKwh: Double, val revKwh: Double, val estimated: Boolean)

    /**
     * Splits the energy used between two counter reads across the clock hours they cover, in
     * proportion to time. A normal poll lands in one hour; a long gap (service off, phone asleep)
     * is spread evenly and flagged estimated, because the real shape inside it is unknown.
     */
    fun slices(prevTs: Long?, nowTs: Long, fwd: Double, rev: Double, zone: ZoneId): List<Slice> {
        val current = hourBucket(nowTs, zone)
        if (prevTs == null || prevTs >= nowTs || nowTs - prevTs > MAX_SPREAD_MS || (fwd == 0.0 && rev == 0.0)) {
            return listOf(Slice(current, fwd, rev, false))
        }
        return spread(prevTs, nowTs, fwd, rev, zone)
    }

    /** Splits [fwd]/[rev] across every clock hour between the two times, even when both are zero. */
    fun spread(startTs: Long, nowTs: Long, fwd: Double, rev: Double, zone: ZoneId): List<Slice> {
        val span = (nowTs - startTs).toDouble()
        val estimated = nowTs - startTs > GAP_MS
        val out = ArrayList<Slice>()
        var cursor = startTs
        while (cursor < nowTs) {
            val h = hourBucket(cursor, zone)
            val end = minOf(nowTs, nextHour(h, zone))
            val frac = (end - cursor) / span
            out.add(Slice(h, fwd * frac, rev * frac, estimated))
            cursor = end
        }
        return out
    }

    /**
     * Removes the hours in [cloud] (already filled by a sync) from a spread-out gap and shares only
     * the energy those hours do not account for between the remaining ones.
     */
    fun aroundCloud(slices: List<Slice>, cloud: Map<Long, HourlyEntity>): List<Slice> {
        val (covered, open) = slices.partition { it.hourTs in cloud }
        if (covered.isEmpty()) return slices
        fun scale(pick: (Slice) -> Double, known: Double): Double {
            val share = open.sumOf(pick)
            return if (share <= 0.0) 0.0 else (slices.sumOf(pick) - known).coerceAtLeast(0.0) / share
        }
        val f = scale({ it.fwdKwh }, covered.sumOf { cloud.getValue(it.hourTs).kwh })
        val r = scale({ it.revKwh }, covered.sumOf { cloud.getValue(it.hourTs).reverseKwh })
        return open.map { it.copy(fwdKwh = it.fwdKwh * f, revKwh = it.revKwh * r) }
    }

    fun mergeHourly(existing: HourlyEntity?, deviceId: String, hourTs: Long, slice: Slice?, powerW: Double?): HourlyEntity {
        val base = existing ?: HourlyEntity(deviceId, hourTs, 0.0)
        return base.copy(
            kwh = base.kwh + (slice?.fwdKwh ?: 0.0),
            reverseKwh = base.reverseKwh + (slice?.revKwh ?: 0.0),
            sumPowerW = base.sumPowerW + (powerW ?: 0.0),
            maxPowerW = maxOf(base.maxPowerW, powerW ?: 0.0),
            samples = base.samples + if (powerW != null) 1 else 0,
            source = if (slice?.estimated == true) Source.ESTIMATED else base.source,
        )
    }

    fun addToDaily(existing: DailyEntity?, deviceId: String, day: String, fwd: Double, rev: Double, estimated: Boolean, powerW: Double?): DailyEntity {
        val base = existing ?: DailyEntity(deviceId, day, 0.0, 0.0)
        return base.copy(
            kwh = base.kwh + fwd,
            reverseKwh = base.reverseKwh + rev,
            peakW = maxOf(base.peakW, powerW ?: 0.0),
            source = if (estimated) Source.ESTIMATED else base.source,
        )
    }
}
