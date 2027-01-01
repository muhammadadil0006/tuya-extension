package com.powerwatch.data

import androidx.room.withTransaction
import com.powerwatch.tuya.DpProfile
import com.powerwatch.tuya.PowerSample
import com.powerwatch.tuya.TuyaVersion
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import java.time.LocalDateTime
import java.time.ZoneId

class Repository(private val db: AppDatabase) {

    val devices: Flow<List<DeviceEntity>> get() = db.devices().observeAll()
    fun device(id: String): Flow<DeviceEntity?> = db.devices().observe(id)
    suspend fun allDevices(): List<DeviceEntity> = db.devices().getAll()

    suspend fun addDevice(
        id: String, name: String, ip: String, localKey: String,
        version: TuyaVersion, profile: DpProfile, now: Long = System.currentTimeMillis(),
    ) {
        db.devices().upsert(
            DeviceEntity(
                id = id, name = name, ip = ip, localKey = localKey, version = version.text,
                profileJson = profile.toJson(), createdAt = now,
                // Re-adding a device (e.g. with a new key) must not lose its meter setup.
                meterCount = db.devices().get(id)?.meterCount ?: 0,
            )
        )
    }

    suspend fun updateProfile(device: DeviceEntity, profile: DpProfile) =
        db.devices().upsert(device.copy(profileJson = profile.toJson()))

    suspend fun setEnabled(id: String, enabled: Boolean) = db.devices().setEnabled(id, enabled)
    suspend fun setIp(id: String, ip: String) = db.devices().setIp(id, ip)

    suspend fun removeDevice(id: String) = db.withTransaction {
        db.readings().deleteForDevice(id)
        db.minutes().deleteForDevice(id)
        db.daily().deleteForDevice(id)
        db.hourly().deleteForDevice(id)
        db.events().deleteForDevice(id)
        db.meters().deleteAbove(id, 0)
        db.devices().delete(id)
    }

    fun meters(deviceId: String): Flow<List<MeterEntity>> = db.meters().observe(deviceId)
    /** The meter's saved settings, or the default thresholds if none were saved. */
    suspend fun meterOnce(deviceId: String, meterNo: Int) = db.meters().get(deviceId, meterNo) ?: MeterEntity(deviceId, meterNo)
    suspend fun metersOnce(device: DeviceEntity) = (1..device.meterCount).map { meterOnce(device.id, it) }

    /** Saves what the user typed; the alert bookkeeping always comes from the stored row. */
    suspend fun saveMeters(meters: List<MeterEntity>) = db.withTransaction {
        for (m in meters) {
            val old = meterOnce(m.deviceId, m.meterNo)
            db.meters().upsert(m.copy(alertedLevel = old.alertedLevel, emailedLevel = old.emailedLevel))
        }
    }
    suspend fun setAlerted(deviceId: String, meterNo: Int, level: Int) = db.withTransaction {
        val m = meterOnce(deviceId, meterNo)
        db.meters().upsert(m.copy(alertedLevel = level, emailedLevel = minOf(m.emailedLevel, level)))
    }
    suspend fun setEmailed(deviceId: String, meterNo: Int, level: Int) = db.withTransaction {
        db.meters().upsert(meterOnce(deviceId, meterNo).copy(emailedLevel = level))
    }

    /** Sets how many meters there are and drops the settings of any meter above that number. */
    suspend fun setMeterCount(deviceId: String, count: Int) = db.withTransaction {
        db.devices().setMeterCount(deviceId, count)
        db.meters().deleteAbove(deviceId, count)
    }

    /** Persist one poll result: raw row, minute bucket, and the energy used since the last read. */
    suspend fun record(
        device: DeviceEntity,
        sample: PowerSample,
        ts: Long = System.currentTimeMillis(),
        zone: ZoneId = ZoneId.systemDefault(),
    ) = db.withTransaction {
        val power = sample.powerW
        if (power != null) {
            db.readings().insert(
                ReadingEntity(
                    deviceId = device.id, ts = ts, powerW = power,
                    currentA = sample.currentA, voltageV = sample.voltageV, energyKwh = sample.energyKwh,
                )
            )
            val bucket = Ingest.minuteBucket(ts)
            db.minutes().upsert(Ingest.mergeMinute(db.minutes().get(device.id, bucket), device.id, bucket, power))
        }
        if (sample.energyKwh == null && power == null) return@withTransaction

        val fwd = Ingest.energyDelta(device.lastCounterKwh, sample.energyKwh)
        val rev = Ingest.energyDelta(device.lastReverseKwh, sample.reverseKwh)
        val spread = Ingest.slices(device.lastCounterTs, ts, fwd, rev, zone)
        // A cloud sync may have filled part of this gap already; do not count that energy twice.
        val slices = if (spread.none { it.estimated }) spread else Ingest.aroundCloud(
            spread,
            db.hourly().getRange(device.id, spread.first().hourTs, spread.last().hourTs + 1)
                .filter { it.source == Source.CLOUD }.associateBy { it.hourTs },
        )
        val currentHour = Ingest.hourBucket(ts, zone)
        val today = Ingest.dayKey(ts, zone)

        // Hourly: every slice, plus this sample's power stats on the current hour.
        for (sl in slices) {
            val withPower = if (sl.hourTs == currentHour) power else null
            db.hourly().upsert(Ingest.mergeHourly(db.hourly().get(device.id, sl.hourTs), device.id, sl.hourTs, sl, withPower))
        }
        if (slices.none { it.hourTs == currentHour }) {
            db.hourly().upsert(Ingest.mergeHourly(db.hourly().get(device.id, currentHour), device.id, currentHour, null, power))
        }
        // Daily: slices grouped by the day their hour falls on; always touch today so empty days exist.
        val byDay = slices.groupBy { Ingest.dayKey(it.hourTs, zone) }.toMutableMap()
        byDay.putIfAbsent(today, emptyList())
        for ((day, parts) in byDay) {
            db.daily().upsert(
                Ingest.addToDaily(
                    db.daily().get(device.id, day), device.id, day,
                    parts.sumOf { it.fwdKwh }, parts.sumOf { it.revKwh }, parts.any { it.estimated },
                    if (day == today) power else null,
                )
            )
        }
        if (sample.energyKwh != null) {
            db.devices().setCounters(device.id, sample.energyKwh, sample.reverseKwh ?: device.lastReverseKwh, ts)
        }
    }

    /**
     * Applies per-hour energy fetched from the Tuya cloud. Hours the app measured live are kept;
     * hours that were missing or only estimated are replaced, and each day's total is adjusted by
     * the same difference so day and hour figures stay consistent. Returns the number of hours written.
     */
    suspend fun applyCloudHours(
        deviceId: String, fwd: Map<Long, Double>, rev: Map<Long, Double>,
        zone: ZoneId = ZoneId.systemDefault(),
    ): Int = db.withTransaction {
        var written = 0
        val dFwd = HashMap<String, Double>()
        val dRev = HashMap<String, Double>()
        for (hourTs in (fwd.keys + rev.keys).sorted()) {
            val existing = db.hourly().get(deviceId, hourTs)
            if (existing != null && existing.source != Source.ESTIMATED && existing.samples > 0) continue
            val newF = fwd[hourTs] ?: existing?.kwh ?: 0.0
            val newR = rev[hourTs] ?: existing?.reverseKwh ?: 0.0
            db.hourly().upsert(
                (existing ?: HourlyEntity(deviceId, hourTs, 0.0)).copy(kwh = newF, reverseKwh = newR, source = Source.CLOUD)
            )
            val day = Ingest.dayKey(hourTs, zone)
            dFwd[day] = (dFwd[day] ?: 0.0) + (newF - (existing?.kwh ?: 0.0))
            dRev[day] = (dRev[day] ?: 0.0) + (newR - (existing?.reverseKwh ?: 0.0))
            written++
        }
        for (day in dFwd.keys) {
            val row = db.daily().get(deviceId, day) ?: DailyEntity(deviceId, day, 0.0, 0.0)
            val date = java.time.LocalDate.parse(day)
            val hrs = db.hourly().getRange(deviceId, date.atStartOfDay(zone).toInstant().toEpochMilli(), date.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli())
            val src = when {
                hrs.any { it.source == Source.ESTIMATED } -> Source.ESTIMATED
                hrs.any { it.source == Source.CLOUD } -> Source.CLOUD
                else -> row.source
            }
            db.daily().upsert(row.copy(kwh = (row.kwh + (dFwd[day] ?: 0.0)).coerceAtLeast(0.0), reverseKwh = (row.reverseKwh + (dRev[day] ?: 0.0)).coerceAtLeast(0.0), source = src))
        }
        written
    }

    suspend fun addEvent(device: DeviceEntity, type: String, detail: String? = null, ts: Long = System.currentTimeMillis()) =
        db.events().insert(EventEntity(deviceId = device.id, deviceName = device.name, ts = ts, type = type, detail = detail))

    suspend fun lastEventType(deviceId: String, types: List<String>): String? = db.events().lastOfTypes(deviceId, types)?.type

    fun events(limit: Int = 300) = db.events().observeRecent(limit)
    suspend fun clearEvents() = db.events().clear()

    suspend fun prune(now: Long = System.currentTimeMillis()) {
        db.readings().deleteOlderThan(now - Retention.RAW_MS)
        db.minutes().deleteOlderThan(now - Retention.MINUTE_MS)
        db.events().deleteOlderThan(now - Retention.EVENT_MS)
    }

    suspend fun todayKwh(id: String, now: Long = System.currentTimeMillis(), zone: ZoneId = ZoneId.systemDefault()): Double? =
        db.daily().get(id, Ingest.dayKey(now, zone))?.kwh

    fun readingsSince(id: String, since: Long) = db.readings().observeSince(id, since)
    fun minutesSince(id: String, since: Long) = db.minutes().observeSince(id, since)
    fun today(id: String, day: String) = db.daily().observeDay(id, day)
    fun monthTotals(id: String) = db.daily().observeMonthTotals(id)
    fun monthDays(id: String, monthPrefix: String) = db.daily().observeMonthDays(id, monthPrefix)
    fun trackedTotal(id: String) = db.daily().observeTrackedTotal(id)
    /** Hourly energy on the days [meters] are switched, needed to split those days between them. */
    fun switchDayHours(id: String, meters: List<MeterEntity>): Flow<List<HourlyEntity>> =
        MeterUsage.splitDays(meters).let { if (it.isEmpty()) flowOf(emptyList()) else db.hourly().observeOnMonthDays(id, it) }

    /** Everything [MeterUsage] needs to split the device's usage, as of [now]. */
    suspend fun meterUsageOnce(device: DeviceEntity, now: LocalDateTime): MeterUsage {
        val meters = metersOnce(device)
        return MeterUsage(
            device.meterCount, meters, daysOnce(device.id, MeterUsage.BEGINNING, now.toLocalDate().toString()),
            switchDayHours(device.id, meters).first(), now,
        )
    }

    suspend fun hoursOnce(id: String, from: Long, to: Long) = db.hourly().getRange(id, from, to)
    fun hoursBetween(id: String, from: Long, to: Long) = db.hourly().observeRange(id, from, to)
    suspend fun daysOnce(id: String, fromDay: String, toDay: String) = db.daily().getRange(id, fromDay, toDay)
    fun daysBetween(id: String, fromDay: String, toDay: String) = db.daily().observeRange(id, fromDay, toDay)
}
